package com.agentos.core.tools

import com.agentos.core.model.Tool

class ToolRegistry {
    private val tools = mutableMapOf<String, Tool>()

    fun register(tool: Tool) {
        tools[tool.name] = tool
    }

    fun requireTool(name: String): Tool =
        tools[name] ?: error("No tool registered for \"$name\"")
}
