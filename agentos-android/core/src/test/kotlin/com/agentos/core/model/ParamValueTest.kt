package com.agentos.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ParamValueTest {

    @Test
    fun `extension functions wrap primitives correctly`() {
        assertEquals(ParamValue.StringValue("hi"), "hi".asParam())
        assertEquals(ParamValue.IntValue(5), 5.asParam())
        assertEquals(ParamValue.LongValue(1_700_000_000_000L), 1_700_000_000_000L.asParam())
        assertEquals(ParamValue.DoubleValue(1.5), 1.5.asParam())
        assertEquals(ParamValue.BooleanValue(true), true.asParam())
    }

    @Test
    fun `long value preserves epoch-millis precision Int would overflow`() {
        val epochMillis = 1_753_000_000_000L // real epoch millis, > Int.MAX_VALUE
        val wrapped = epochMillis.asParam() as ParamValue.LongValue
        assertEquals(epochMillis, wrapped.value)
    }

    @Test
    fun `struct and list values nest correctly`() {
        val struct = ParamValue.StructValue(mapOf("name" to "Priya".asParam(), "age" to 30.asParam()))
        val list = ParamValue.ListValue(listOf(struct, struct))
        assertEquals(2, list.items.size)
        assertEquals(ParamValue.StringValue("Priya"), (list.items[0] as ParamValue.StructValue).fields["name"])
    }
}
