package com.aussie.tv.data

import org.junit.Assert.assertTrue
import org.junit.Test

class TubePoTokenTest {
    @Test
    fun disabledWhenBlank() {
        assertTrue(TubePoToken.fromUrl("") === TubePoToken.None)
        assertTrue(TubePoToken.fromUrl("   ") === TubePoToken.None)
        assertTrue(TubePoToken.fromUrl(null) === TubePoToken.None)
    }

    @Test
    fun enabledWhenConfigured() {
        assertTrue(TubePoToken.fromUrl("http://127.0.0.1:8080/token") is TubePoToken.HttpProvider)
    }
}
