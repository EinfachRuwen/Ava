package com.example.ava.esphome.voiceassistant

/**
 * LOKAL (Fork ruwen): eigene Klänge wie beim Pi-Satelliten im Wohnzimmer.
 *
 * - STT-Sound beim Sprechende (Zufall nach Gewicht)
 * - Denken-Pad während Claude nachdenkt
 * - Übergang Denken -> Antwort, der an der aktuellen Stelle der 5-s-Welle des Pads ansetzt
 * - Klingeln ohne Pausen: Timer (Schleife) und Wecker (Anstieg einmal, dann Schleife), max. 15 min
 */
interface LokalKlang : AutoCloseable {
    /** Spielt einen STT-Sound (Sprechende erkannt). */
    fun sttSound(volume: Float)

    /** Startet das Denken-Pad (ersetzt einen noch laufenden STT-Sound). */
    fun denkenStart(volume: Float)

    /** Ob das Denken-Pad gerade läuft. */
    val denkenLaeuft: Boolean

    /**
     * Spielt den Übergang an der passenden Stelle der Pad-Welle, beendet das Pad
     * und ruft [startAntwort] nach dem Vorlauf auf.
     */
    fun uebergang(volume: Float, startAntwort: () -> Unit)

    /** Beendet STT-Sound, Denken-Pad und einen wartenden Antwortstart. */
    fun denkenStopp()

    /**
     * Klingeln mit Profil "Timerton" oder "Weckton". [onEnde] wird nur aufgerufen,
     * wenn das Klingeln von selbst endet (Höchstdauer), nicht bei [klingelnStopp].
     */
    fun klingeln(profil: String, volume: Float, onEnde: () -> Unit)

    fun klingelnStopp()
}

const val TIMERTON = "Timerton"
const val WECKTON = "Weckton"
val KLINGEL_PROFILE = setOf(TIMERTON, WECKTON)
