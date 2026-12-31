package app.translateme.log

import java.io.File

/**
 * What the process really occupies. The native heap counter also includes address space that the translation engine
 * only reserves: it showed more than twice as much.
 */
fun memoryUse(status: String = runCatching { File("/proc/self/status").readText() }.getOrDefault("")): String {
    fun megabytes(name: String) = Regex("(?m)^$name:\\s*(\\d+) kB").find(status)?.let { it.groupValues[1].toLong() / 1_000 }
    return "memory ${megabytes("VmRSS") ?: "?"} MB, peak ${megabytes("VmHWM") ?: "?"} MB"
}
