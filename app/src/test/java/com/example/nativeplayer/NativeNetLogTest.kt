package com.example.nativeplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The test builds' request lines name a stream without its signature or token values. */
class NativeNetLogTest {
    @Test
    fun describeKeepsTheStreamAndDropsTheSecrets() {
        val url = "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=9999999999&ei=EEE&ip=203.0.113.9" +
            "&itag=248&c=VISIONOS&mime=video%2Fwebm&clen=123456&dur=212.0&n=NNNsecretN&sig=SIGSECRET&lsig=LSIGSECRET&pot=POTSECRET&cpn=CPN"
        val d = NativeNetLog.describe(url)
        assertTrue(d, d.contains("itag=248"))
        assertTrue(d, d.contains("c=VISIONOS"))
        assertTrue(d, d.contains("host=rr3---sn-abc"))
        assertTrue(d, d.contains("mime=video/webm"))
        assertTrue(d, d.contains("has=n,pot,sig,lsig,cpn,ip"))
        for (secret in listOf("NNNsecretN", "SIGSECRET", "LSIGSECRET", "POTSECRET", "203.0.113.9", "EEE")) {
            assertFalse(d, d.contains(secret))
        }
    }
}
