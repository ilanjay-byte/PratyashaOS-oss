package com.agentos.app.travel

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GeocodingConnectorTest {

    @Test
    fun `extracts lat-lon from a real-shaped Nominatim response`() {
        // Real response captured live from nominatim.openstreetmap.org during development
        // (Eiffel Tower) — not a guessed shape.
        val json = """
            [{"place_id":98616190,"licence":"Data (c) OpenStreetMap contributors, ODbL 1.0.",
              "osm_type":"way","osm_id":5013364,"lat":"48.8582599","lon":"2.2945006",
              "class":"man_made","type":"tower","place_rank":30,"importance":0.62,
              "addresstype":"man_made","name":"Tour Eiffel","display_name":"Tour Eiffel, Paris",
              "boundingbox":["48.8574753","48.8590453","2.2933119","2.2956897"]}]
        """.trimIndent()
        val result = parseGeocodeResult(json)
        requireNotNull(result)
        assertEquals(48.8582599, result.lat, 0.0001)
        assertEquals(2.2945006, result.lng, 0.0001)
    }

    @Test
    fun `an empty array (no match) returns null instead of throwing`() {
        assertNull(parseGeocodeResult("[]"))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        // Same "impure caller catches it, pure parser stays honest" split as
        // parseCallerIdInfo/parseFirstPixabayVideo.
        assertThrows(JSONException::class.java) { parseGeocodeResult("not json at all") }
    }

    @org.junit.Test
    fun `area name from a Nominatim reverse reply`() {
        val json = """{"address":{"road":"Hennur Main Road","suburb":"Kalyan Nagar","city":"Bengaluru","state":"Karnataka"}}"""
        org.junit.Assert.assertEquals("Hennur Main Road, Kalyan Nagar, Bengaluru", parseAreaName(json))
        org.junit.Assert.assertNull(parseAreaName("""{"error":"Unable to geocode"}"""))
    }

    // Live Nominatim reply for "Manyata" with a viewbox around north-east Bengaluru (2026-12-04),
    // trimmed to the fields used. Unbiased, the same query returned a village in Tanzania.
    private val manyataNearby = """
        [{"lat":"12.8981","lon":"77.7744","importance":0.08,"display_name":"Manyata (u/c), Nerige"},
         {"lat":"13.0196","lon":"77.6550","importance":0.0001,"display_name":"Manyata, Babusab Palya"},
         {"lat":"13.0482891","lon":"77.6211004","importance":0.1816,"display_name":"Manyata Tech Park, Kempapura"},
         {"lat":"13.0544","lon":"77.6226","importance":0.0801,"display_name":"Manyata Residency"}]
    """.trimIndent()
    private val kalyanNagar = LatLng(13.03, 77.66)

    @Test
    fun `picks the most important nearby result, not Nominatim's first`() {
        assertEquals(LatLng(13.0482891, 77.6211004), selectGeocodeResult(manyataNearby, kalyanNagar))
    }

    @Test
    fun `a far-away result only counts when nothing is nearby`() {
        val json = """[{"lat":"-6.0243941","lon":"36.6405974","importance":0.3},{"lat":"13.0482891","lon":"77.6211004","importance":0.18}]"""
        assertEquals(LatLng(13.0482891, 77.6211004), selectGeocodeResult(json, kalyanNagar))
        val onlyFar = """[{"lat":"28.6139","lon":"77.2090","importance":0.5}]"""
        assertEquals(LatLng(28.6139, 77.2090), selectGeocodeResult(onlyFar, kalyanNagar))
    }

    @Test
    fun `no results gives null with a bias too`() {
        assertNull(selectGeocodeResult("[]", kalyanNagar))
    }
}
