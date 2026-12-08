package com.example.ava.esphome.voiceassistant

import com.example.ava.esphome.mediaplayer.MediaPlayer

interface VoiceOutput : AutoCloseable {
    /**
     * Plays a TTS response.
     */
    fun playTTS(ttsUrl: String, onCompletion: () -> Unit = {})

    /**
     * Plays an announcement, optionally with a preannounce sound.
     */
    fun playAnnouncement(
        preannounceUrl: String = "",
        mediaUrl: String,
        onCompletion: () -> Unit = {}
    )

    /**
     * Plays the wake sound.
     */
    suspend fun playWakeSound(onCompletion: () -> Unit = {})

    /**
     * Plays the timer finished sound. The [onCompletion] callback indicates whether the
     * the timer finished sound should be repeated.
     */
    suspend fun playTimerFinishedSound(onCompletion: (repeat: Boolean) -> Unit = {})

    /**
     * Plays the error sound.
     */
    suspend fun playErrorSound(onCompletion: () -> Unit = {})

    /**
     * Ducks the media player volume.
     */
    fun duck()

    /**
     * Un-ducks the media player volume.
     */
    fun unDuck()

    /**
     * Stops any currently playing response or sound.
     */
    fun stopTTS()

    // LOKAL (Fork ruwen): eigene Klänge, siehe LokalKlang
    /** Sprechende erkannt: STT-Sound. */
    fun playSttSound() {}

    /** Claude denkt nach: Denken-Pad. */
    fun startThinking() {}

    /** Denken-Pad und wartende Übergänge beenden. */
    fun stopThinking() {}

    /** Wecker klingeln lassen; [onEnd] wenn er nach der Höchstdauer von selbst endet. */
    fun startAlarm(profile: String, onEnd: () -> Unit) {}

    /** Ton für Timer setzen (Timerton | Weckton). */
    suspend fun setTimerSound(profile: String) {}
}

class VoiceOutputImpl(
    private val ttsPlayer: MediaPlayer,
    private val mediaPlayer: MediaPlayer,
    private val enableWakeSound: suspend () -> Boolean,
    private val wakeSound: suspend () -> String,
    private val timerFinishedSound: suspend () -> String,
    private val repeatTimerFinishedSound: suspend () -> Boolean,
    private val enableErrorSound: suspend () -> Boolean,
    private val errorSound: suspend () -> String,
    private val klang: LokalKlang? = null,
    private val timerProfile: suspend () -> String = { TIMERTON },
    private val saveTimerProfile: suspend (String) -> Unit = {},
    volume: Float = 1.0f,
    muted: Boolean = false,
    private val duckMultiplier: Float = 0.5f
) : VoiceOutput, MediaPlayer by mediaPlayer {
    private var _isDucked = false

    init {
        ttsPlayer.volume = volume
        ttsPlayer.muted = muted
        mediaPlayer.volume = volume
        mediaPlayer.muted = muted
    }

    override var volume
        get() = ttsPlayer.volume
        set(value) {
            ttsPlayer.volume = value
            mediaPlayer.volume = if (_isDucked) value * duckMultiplier else value
        }

    override var muted
        get() = ttsPlayer.muted
        set(value) {
            ttsPlayer.muted = value
            mediaPlayer.muted = value
        }

    private val klangVolume: Float
        get() = if (ttsPlayer.muted) 0f else ttsPlayer.volume

    override fun playTTS(ttsUrl: String, onCompletion: () -> Unit) {
        val k = klang
        if (k != null && k.denkenLaeuft) {
            // Fließender Übergang vom Denken-Pad in die Antwort
            k.uebergang(klangVolume) { ttsPlayer.play(ttsUrl, onCompletion) }
        } else {
            k?.denkenStopp()
            ttsPlayer.play(ttsUrl, onCompletion)
        }
    }

    override fun playSttSound() {
        klang?.sttSound(klangVolume)
    }

    override fun startThinking() {
        klang?.denkenStart(klangVolume)
    }

    override fun stopThinking() {
        klang?.denkenStopp()
    }

    override fun startAlarm(profile: String, onEnd: () -> Unit) {
        klang?.klingeln(profile, klangVolume, onEnd) ?: onEnd()
    }

    override suspend fun setTimerSound(profile: String) {
        if (profile in KLINGEL_PROFILE) saveTimerProfile(profile)
    }

    override fun playAnnouncement(
        preannounceUrl: String,
        mediaUrl: String,
        onCompletion: () -> Unit
    ) {
        val urls = if (preannounceUrl.isNotEmpty()) {
            listOf(preannounceUrl, mediaUrl)
        } else {
            listOf(mediaUrl)
        }
        ttsPlayer.play(urls, onCompletion)
    }

    override suspend fun playWakeSound(onCompletion: () -> Unit) {
        if (enableWakeSound()) {
            ttsPlayer.play(wakeSound(), onCompletion)
        } else onCompletion()
    }

    override suspend fun playTimerFinishedSound(onCompletion: (repeat: Boolean) -> Unit) {
        val k = klang
        if (k != null) {
            // Lückenlos im Kreis bis "Stopp" oder Höchstdauer; danach nicht wiederholen
            k.klingeln(timerProfile(), klangVolume) { onCompletion(false) }
            return
        }
        val repeat = repeatTimerFinishedSound()
        ttsPlayer.play(timerFinishedSound()) {
            onCompletion(repeat)
        }
    }

    override suspend fun playErrorSound(onCompletion: () -> Unit) {
        if (enableErrorSound()) {
            ttsPlayer.play(errorSound(), onCompletion)
        } else onCompletion()
    }

    override fun duck() {
        _isDucked = true
        mediaPlayer.volume = ttsPlayer.volume * duckMultiplier
        // The player should gain audio focus when initialized,
        // ducking any external audio.
        ttsPlayer.requestFocus()
    }

    override fun unDuck() {
        _isDucked = false
        mediaPlayer.volume = ttsPlayer.volume
    }

    override fun stopTTS() {
        klang?.denkenStopp()
        klang?.klingelnStopp()
        ttsPlayer.stop()
    }

    override fun close() {
        klang?.close()
        (ttsPlayer as? AutoCloseable)?.close()
        (mediaPlayer as? AutoCloseable)?.close()
    }
}
