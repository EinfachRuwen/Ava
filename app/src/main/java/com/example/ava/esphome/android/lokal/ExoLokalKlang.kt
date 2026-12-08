package com.example.ava.esphome.android.lokal

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.ava.esphome.voiceassistant.LokalKlang
import com.example.ava.esphome.voiceassistant.WECKTON
import timber.log.Timber
import kotlin.math.pow
import kotlin.random.Random

private const val DIR = "asset:///sounds/custom"

/** STT-Sounds mit Gewicht (wie LOKAL_STT_SOUND auf dem Pi). */
private val STT_SOUNDS = listOf("stt_06" to 7.0, "stt_04" to 1.0, "stt_05" to 1.0, "stt_08" to 1.0)

/** Pegel des Denken-Pads (dBFS) je 0,25 s über eine 5-s-Periode, gemessen aus denken_pad.wav. */
private val ENV_DB = doubleArrayOf(
    -60.0, -53.0, -37.0, -30.0, -33.0, -30.0, -23.0, -26.0, -32.0, -26.0,
    -27.0, -38.0, -38.0, -43.0, -59.0, -71.0, -77.0, -84.0, -91.0, -98.0
)
private const val PERIOD_MS = 5000L
private const val ON_DB = -28.0

/** Antwort startet so viele ms nach Beginn des Übergangs; der Übergang klingt unter der Stimme aus. */
private const val VORLAUF_MS = 900L
private const val KLINGEL_MAX_MS = 15 * 60 * 1000L

@OptIn(UnstableApi::class)
class ExoLokalKlang(private val context: Context) : LokalKlang {
    private val handler = Handler(Looper.getMainLooper())
    private var fx: ExoPlayer? = null          // STT-Sound und Denken-Pad (teilen sich den Platz wie auf dem Pi)
    private var denkenAktiv = false
    private var ueber: ExoPlayer? = null       // Übergang, eigener Player, überlappt mit der Antwort
    private var klingel: ExoPlayer? = null
    private val pending = mutableListOf<Runnable>()

    private fun player(): ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_ASSISTANT)
                .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                .build(),
            false
        )
        .build()

    private fun later(ms: Long, block: () -> Unit) {
        lateinit var r: Runnable
        r = Runnable { pending.remove(r); block() }
        pending.add(r)
        handler.postDelayed(r, ms)
    }

    private fun spiele(name: String, volume: Float, repeat: Boolean = false): ExoPlayer =
        player().apply {
            this.volume = volume
            repeatMode = if (repeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            setMediaItem(MediaItem.fromUri("$DIR/$name.ogg"))
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) release()
                }
            })
            playWhenReady = true
            prepare()
        }

    private fun fxStopp() {
        fx?.release()
        fx = null
        denkenAktiv = false
    }

    override fun sttSound(volume: Float) {
        fxStopp()
        var r = Random.nextDouble() * STT_SOUNDS.sumOf { it.second }
        val name = STT_SOUNDS.first { r -= it.second; r < 0 }.first
        fx = spiele(name, volume)
    }

    override fun denkenStart(volume: Float) {
        fxStopp()
        fx = spiele("denken", volume)
        denkenAktiv = true
    }

    override val denkenLaeuft: Boolean
        get() = denkenAktiv && fx?.isPlaying == true

    private fun gain(posMs: Long): Float {
        val i = (posMs % PERIOD_MS) / 250.0
        val j = i.toInt() % ENV_DB.size
        val k = (j + 1) % ENV_DB.size
        val f = i - i.toInt()
        val db = ENV_DB[j] * (1 - f) + ENV_DB[k] * f
        return 10.0.pow((db - ON_DB) / 20).coerceIn(0.03, 1.25).toFloat()
    }

    override fun uebergang(volume: Float, startAntwort: () -> Unit) {
        val g = gain(fx?.currentPosition ?: 0L)
        ueber?.release()
        val p = runCatching { spiele("uebergang", (volume * g).coerceAtMost(1f)) }
            .onFailure { Timber.e(it, "Übergang fehlgeschlagen") }
            .getOrNull()
        if (p == null) {
            fxStopp(); startAntwort(); return
        }
        ueber = p
        // Denken-Pad aus, der Übergang beginnt mit demselben Akkord
        later(30) { fxStopp() }
        if (g < 0.98f) for (i in 1..8) later(25L * i) {
            if (ueber === p) p.volume = (volume * (g + (1 - g) * i / 8)).coerceAtMost(1f)
        }
        later(VORLAUF_MS) { startAntwort() }
    }

    override fun denkenStopp() {
        pending.forEach { handler.removeCallbacks(it) }
        pending.clear()
        fxStopp()
    }

    override fun klingeln(profil: String, volume: Float, onEnde: () -> Unit) {
        klingelnStopp()
        val p = player()
        p.volume = volume
        if (profil == WECKTON) {
            // Anstieg einmal (4,5 min lauter werdend), dann die volle Fassung lückenlos im Kreis
            p.addMediaItem(MediaItem.fromUri("$DIR/wecker_anstieg.ogg"))
            p.addMediaItem(MediaItem.fromUri("$DIR/wecker_voll.ogg"))
            p.repeatMode = Player.REPEAT_MODE_OFF
            p.addListener(object : Player.Listener {
                override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                    if (p.currentMediaItemIndex == 1) p.repeatMode = Player.REPEAT_MODE_ONE
                }
            })
        } else {
            p.setMediaItem(MediaItem.fromUri("$DIR/timer.ogg"))
            p.repeatMode = Player.REPEAT_MODE_ONE
        }
        p.playWhenReady = true
        p.prepare()
        klingel = p
        handler.postDelayed(klingelEnde, KLINGEL_MAX_MS)
        this.onEnde = onEnde
    }

    private var onEnde: (() -> Unit)? = null
    private val klingelEnde = Runnable {
        Timber.d("Klingeln nach Höchstdauer beendet")
        val cb = onEnde
        klingelnStopp()
        cb?.invoke()
    }

    override fun klingelnStopp() {
        handler.removeCallbacks(klingelEnde)
        onEnde = null
        klingel?.release()
        klingel = null
    }

    override fun close() {
        denkenStopp()
        ueber?.release()
        ueber = null
        klingelnStopp()
    }
}
