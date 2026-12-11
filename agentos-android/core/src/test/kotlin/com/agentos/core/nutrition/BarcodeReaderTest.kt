package com.agentos.core.nutrition

import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Real F34 photos (upright, grayscale, 1600 px long side — the scale LabelReader decodes at). */
class BarcodeReaderTest {
    private fun luminance(name: String): Triple<ByteArray, Int, Int> {
        val img = ImageIO.read(assertNotNull(javaClass.getResourceAsStream("/barcodes/$name.jpg"), name))
        val gray = BufferedImage(img.width, img.height, BufferedImage.TYPE_BYTE_GRAY).apply { graphics.drawImage(img, 0, 0, null) }
        val bytes = ByteArray(img.width * img.height)
        gray.raster.getDataElements(0, 0, img.width, img.height, bytes)
        return Triple(bytes, img.width, img.height)
    }

    private fun read(name: String): Barcode? = luminance(name).let { (l, w, h) -> BarcodeReader.decode(l, w, h) }

    @Test
    fun `barcode printed sideways (Hershey's)`() = assertEquals("8901071702102", read("f34_hershey_spread")?.digits)

    @Test
    fun `curved, blurred bottle barcode is not read (Pop kombucha) - nothing rather than wrong`() =
        assertNull(read("f34_pop_kombucha"))

    @Test
    fun `no barcode in the photo`() = assertNull(read("f34_cheese_slices_no_barcode"))

    @Test
    fun `chilli sauce jar - curved and tilted, never a wrong number`() {
        // Printed: 0 784823 948142.
        val r = read("f34_chilli_sauce")
        if (r != null) assertEquals("0784823948142", r.digits)
    }

    @Test
    fun `downscale averages`() {
        val (out, w, h) = BarcodeReader.downscale(byteArrayOf(0, 100, 50, 50, 10, 30, 70, 90), 4, 2, 0.5)
        assertEquals(2, w); assertEquals(1, h)
        assertEquals(listOf<Byte>(35, 65), out.toList())
    }

    @Test
    fun `rotation is a quarter turn clockwise`() {
        // 3x2:  a b c      2x3 (clockwise):  d a
        //       d e f                        e b
        //                                    f c
        val r = BarcodeReader.rotate90(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2)
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), r.toList())
    }
}
