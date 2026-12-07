package com.explainmystatement.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DescriptorDecoderTest {
    @Test
    fun `decodes well-known descriptors`() {
        assertEquals("iFood", DescriptorDecoder.decode("IFD*RESTAURANTE BOM").merchant)
        assertEquals("Netflix", DescriptorDecoder.decode("NETFLIX.COM").merchant)
        assertEquals("Apple", DescriptorDecoder.decode("APPLE.COM/BILL").merchant)
        assertEquals("EBANX", DescriptorDecoder.decode("EBN*GAMESTORE").merchant)
    }

    @Test
    fun `a known brand wins over the payment processor prefix`() {
        assertEquals("Spotify", DescriptorDecoder.decode("EBN*SPOTIFY").merchant)
    }

    @Test
    fun `payment processors are medium confidence`() {
        val decoded = DescriptorDecoder.decode("PAG*JOSEDASILVA")
        assertEquals("PagSeguro (PagBank)", decoded.merchant)
        assertEquals(Confidence.MEDIUM, decoded.confidence)
    }

    @Test
    fun `unknown descriptors are not guessed`() {
        val decoded = DescriptorDecoder.decode("XPTO COMERCIO LTDA")
        assertNull(decoded.merchant)
        assertEquals(Confidence.NONE, decoded.confidence)
        assertEquals(true, decoded.explanation.startsWith("Não identificado"))
    }

    @Test
    fun `merchant key groups the same brand across descriptor variants`() {
        assertEquals(DescriptorDecoder.merchantKey("NETFLIX.COM"), DescriptorDecoder.merchantKey("NETFLIX.COM 0800"))
        assertEquals(DescriptorDecoder.merchantKey("LOJA XYZ 123"), DescriptorDecoder.merchantKey("LOJA XYZ 456"))
    }

    @Test
    fun `merchant key does not merge different issuer fees`() {
        assertEquals(false, DescriptorDecoder.merchantKey("ANUIDADE") == DescriptorDecoder.merchantKey("JUROS ROTATIVO"))
    }
}
