package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BestLinkPickerTest {
    private fun s(name: String) = StreamItem(name = name, url = "https://x/$name", addonName = "A", addonId = "a")
    private fun ok(mbps: Double, firstByte: Long = 800) = VodProbe(LiveProbeState.Verified, firstByte, mbps)
    private fun f(probe: VodProbe? = null, cached: Boolean = false, adv: Int, eff: Int = adv, memory: Int = 0) =
        BestLinkPicker.Facts(probe, cached, adv, eff, memory)

    @Test
    fun picksTestedFullHdFirstAndNeverUntestedLinks() {
        val untested4k = s("untested 4k")
        val dead1080 = s("dead 1080")
        val slow1080 = s("slow 1080")
        val fast1080 = s("fast 1080")
        val cached1080 = s("cached 1080")
        val tested4k = s("tested 4k")
        val tested720 = s("tested 720")
        val failedBefore = s("failed before 1080")
        val facts = mapOf(
            untested4k to f(adv = 2160),
            dead1080 to f(probe = VodProbe(LiveProbeState.Dead), adv = 1080),
            slow1080 to f(probe = ok(6.0), adv = 1080),
            fast1080 to f(probe = ok(20.0), adv = 1080),
            cached1080 to f(cached = true, adv = 1080),
            tested4k to f(probe = ok(40.0), adv = 2160),
            tested720 to f(probe = ok(30.0), adv = 720),
            failedBefore to f(probe = ok(50.0), adv = 1080, memory = -3),
        )
        val order = BestLinkPicker.order(facts.keys.toList()) { facts.getValue(it) }
        assertEquals(listOf(fast1080, slow1080, cached1080, tested4k, tested720), order)
    }

    @Test
    fun aLinkTooSlowForFullHdHereDropsBelowFullHd() {
        val choppy = s("choppy 1080")
        val smooth720 = s("smooth 720")
        val facts = mapOf(
            choppy to f(probe = ok(3.0), adv = 1080, eff = 720),
            smooth720 to f(probe = ok(9.0), adv = 720),
        )
        assertEquals(listOf(smooth720, choppy), BestLinkPicker.order(facts.keys.toList()) { facts.getValue(it) })
    }

    @Test
    fun startsImmediatelyOnlyOnAFastQuickTestedFullHdLink() {
        assertTrue(BestLinkPicker.isStrong(f(probe = ok(12.0, 900), adv = 1080)))
        assertFalse(BestLinkPicker.isStrong(f(probe = ok(6.0, 900), adv = 1080)))
        assertFalse(BestLinkPicker.isStrong(f(probe = ok(12.0, 4_000), adv = 1080)))
        assertFalse(BestLinkPicker.isStrong(f(cached = true, adv = 1080)))
    }

    @Test
    fun nothingTestedMeansNothingAutoPlays() {
        val a = s("a 1080")
        assertTrue(BestLinkPicker.order(listOf(a)) { f(adv = 1080) }.isEmpty())
    }
}
