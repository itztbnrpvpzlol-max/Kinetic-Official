package com.kinetic.app.engine

object PlaybackStats {
    private var frames = 0
    private var stalls = 0
    private var longestGap = 0L
    private var draws = 0
    private var slowDraws = 0
    private var longestDraw = 0L
    private var drawTotal = 0L

    @Synchronized
    fun videoFrame(gapNs: Long) {
        if (gapNs !in 1..2_000_000_000L) return
        frames++
        if (gapNs > 120_000_000L) stalls++
        if (gapNs > longestGap) longestGap = gapNs
    }

    @Synchronized
    fun draw(ns: Long) {
        draws++
        drawTotal += ns
        if (ns > 50_000_000L) slowDraws++
        if (ns > longestDraw) longestDraw = ns
    }

    @Synchronized
    fun take(): String {
        val text = if (frames == 0 && draws == 0) {
            "Nothing recorded yet. Play a clip with an effect, then check again."
        } else {
            "Video: $frames frames, $stalls freezes, longest ${longestGap / 1_000_000} ms\n" +
                "Drawing: average ${if (draws == 0) 0 else drawTotal / draws / 1_000_000} ms, $slowDraws slow, longest ${longestDraw / 1_000_000} ms"
        }
        frames = 0
        stalls = 0
        longestGap = 0L
        draws = 0
        slowDraws = 0
        longestDraw = 0L
        drawTotal = 0L
        return text
    }
}
