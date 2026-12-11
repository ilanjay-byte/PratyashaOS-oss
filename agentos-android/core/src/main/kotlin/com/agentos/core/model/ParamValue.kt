package com.agentos.core.model

/**
 * Typed wrapper for tool call parameters/output — a task graph node's
 * parameters arrive as a loosely-typed map, and ToolResult.output feeds the
 * next node, so both sides need a shape that isn't just `Any`.
 */
sealed class ParamValue {
    data class StringValue(val value: String) : ParamValue()
    data class IntValue(val value: Int) : ParamValue()
    // Epoch-millis timestamps (calendar/alarm times) overflow Int (~2.1B max
    // vs ~1.7T current epoch millis) — always use LongValue for those.
    data class LongValue(val value: Long) : ParamValue()
    data class DoubleValue(val value: Double) : ParamValue()
    data class BooleanValue(val value: Boolean) : ParamValue()
    data class ListValue(val items: List<ParamValue>) : ParamValue()
    data class StructValue(val fields: Map<String, ParamValue>) : ParamValue()
}

fun String.asParam(): ParamValue = ParamValue.StringValue(this)
fun Int.asParam(): ParamValue = ParamValue.IntValue(this)
fun Long.asParam(): ParamValue = ParamValue.LongValue(this)
fun Double.asParam(): ParamValue = ParamValue.DoubleValue(this)
fun Boolean.asParam(): ParamValue = ParamValue.BooleanValue(this)
