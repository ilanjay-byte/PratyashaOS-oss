package com.agentos.app.web

import java.io.File
import org.junit.Test
import org.junit.Assert.assertTrue

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A guard 3. Plain HTTP is permitted app-wide only so the
 * browser can open HTTP sites after its warning (res/xml/network_security_config.xml). Nothing
 * else may use it: this fails the build if a string literal outside the browser code holds an
 * http:// address.
 */
class NoPlainHttpOutsideBrowserTest {
    private val literal = Regex(""""[^"\n]*http://[A-Za-z0-9\[]""")

    @Test
    fun `no http addresses outside the browser`() {
        val roots = listOf(File("src/main/java"), File("../core/src/main/kotlin"))
        assertTrue("run from the app module directory", roots.all { it.isDirectory })
        val offenders = roots.flatMap { root ->
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .filterNot { it.invariantSeparatorsPath.contains("/web/") }
                .flatMap { file ->
                    file.readLines().mapIndexedNotNull { i, line ->
                        if (literal.containsMatchIn(line)) "${file.path}:${i + 1}: ${line.trim()}" else null
                    }
                }
        }
        assertTrue("Plain-HTTP addresses outside the browser:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }
}
