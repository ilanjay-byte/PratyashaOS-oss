package com.agentos.app.travel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TomTomRoutingParseTest {
    // Trimmed from a real calculateRoute reply (Horamavu → MG Road, 2026-11-09), plus a jam section.
    private val json = """
    {"formatVersion":"0.0.12","routes":[
      {"summary":{"lengthInMeters":11304,"travelTimeInSeconds":2345,"trafficDelayInSeconds":240,
                  "noTrafficTravelTimeInSeconds":1808,"historicTrafficTravelTimeInSeconds":2761},
       "legs":[{"points":[{"latitude":13.027,"longitude":77.66},{"latitude":13.01851,"longitude":77.65524},{"latitude":12.9756,"longitude":77.6066}]}],
       "sections":[{"sectionType":"TRAVEL_MODE","startPointIndex":0,"endPointIndex":2},
                   {"sectionType":"TRAFFIC","startPointIndex":1,"endPointIndex":2,"simpleCategory":"JAM","delayInSeconds":240}],
       "guidance":{"instructions":[
         {"routeOffsetInMeters":0,"pointIndex":0,"street":"Horamavu Main Road"},
         {"routeOffsetInMeters":1306,"pointIndex":1,"street":"100 Ft Road"},
         {"routeOffsetInMeters":9000,"pointIndex":2,"street":"Wheeler Road"}]}},
      {"summary":{"lengthInMeters":18657,"travelTimeInSeconds":2479,"trafficDelayInSeconds":0,
                  "noTrafficTravelTimeInSeconds":2076},
       "legs":[{"points":[{"latitude":13.027,"longitude":77.66},{"latitude":12.9756,"longitude":77.6066}]}],
       "guidance":{"instructions":[
         {"routeOffsetInMeters":0,"pointIndex":0,"street":"100 Ft Road"},
         {"routeOffsetInMeters":500,"pointIndex":0,"street":"Outer Ring Road"},
         {"routeOffsetInMeters":15000,"pointIndex":1,"street":"Wheeler Road"}]}}
    ]}
    """

    @Test fun `parses times, shape, jams and distinct via roads`() {
        val routes = parseTomTomRoutes(json)
        assertEquals(2, routes.size)
        val a = routes[0].option
        assertEquals(2345, a.travelSeconds); assertEquals(1808, a.noTrafficSeconds); assertEquals(2761, a.historicSeconds)
        assertEquals(240, a.delaySeconds); assertEquals(3, routes[0].points.size)
        assertEquals("100 Ft Road", a.via) // 7.7 km of the 11.3
        assertEquals(1, a.jams.size); assertEquals("100 Ft Road", a.jams[0].road); assertEquals(240, a.jams[0].delaySeconds)
        val b = routes[1].option
        assertEquals("Outer Ring Road", b.via)
        assertNull(b.historicSeconds)
    }

    @Test fun `prediction replies without guidance still parse`() {
        val r = parseTomTomRoutes("""{"routes":[{"summary":{"lengthInMeters":11304,"travelTimeInSeconds":2200,"noTrafficTravelTimeInSeconds":1808},"legs":[]}]}""")
        assertEquals(2200, r.single().option.travelSeconds)
        assertNull(r.single().option.via)
    }
}
