package id.androp.probe.airdrop

import id.androp.probe.ProbeLog
import org.junit.Assert.assertEquals
import org.junit.Test

class ResponderRoutingTest {
    @Test
    fun infoAndAskSucceedOthersAre404() {
        val r = AirdropResponderProbe(ProbeLog.noop())
        assertEquals(200, r.route("GET", "/Info").status)
        assertEquals(200, r.route("POST", "/Ask").status)
        assertEquals(404, r.route("GET", "/Nope").status)
        assertEquals(400, r.route("", "/Info").status)
    }
}
