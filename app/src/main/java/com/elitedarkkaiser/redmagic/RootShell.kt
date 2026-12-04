package com.elitedarkkaiser.redmagic

import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStream
import java.io.InputStreamReader

object RootShell {

    fun hasRoot(): Boolean {
        val output = execForOutput("id")
        return output?.contains("uid=0") == true
    }

    fun exec(command: String): Boolean {
        return execInteractive(command) || execSuC(command)
    }

    fun execForOutput(command: String): String? {
        return execForOutputInteractive(command) ?: execForOutputSuC(command)
    }

    /**
     * Runs [command] as root and hands over each line it prints as soon as it is printed, which is
     * how a long script says how far it has got. True if the shell ran and exited cleanly.
     *
     * Tried the way [exec] tries: the script piped to `su`, and failing that given to `su -c`. The
     * second only if the first printed nothing at all, since a script that got part of the way is
     * not one to start over.
     */
    fun execStreaming(command: String, onLine: (String) -> Unit): Boolean {
        var printed = false
        val seen: (String) -> Unit = { line ->
            printed = true
            onLine(line)
        }
        val piped = stream(seen) {
            Runtime.getRuntime().exec("su").also { process ->
                DataOutputStream(process.outputStream).use { os ->
                    os.writeBytes("$command\n")
                    os.writeBytes("exit\n")
                    os.flush()
                }
            }
        }
        if (piped || printed) return piped
        return stream(seen) { Runtime.getRuntime().exec(arrayOf("su", "-c", command)) }
    }

    private fun stream(onLine: (String) -> Unit, start: () -> Process): Boolean {
        return try {
            val process = start()
            val err = drain(process.errorStream)
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
            val result = process.waitFor() == 0
            err.join()
            result
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Reads a stream to the end on a thread of its own, so nothing upstream of [drain] can ever
     * be the thing that fills the pipe and stalls the child.
     */
    private fun drain(stream: InputStream): Thread {
        val reader = BufferedReader(InputStreamReader(stream))
        val thread = Thread { runCatching { while (reader.readLine() != null) { /* discarded */ } } }
        thread.isDaemon = true
        thread.start()
        return thread
    }

    /** Same as [drain], but keeps what it read instead of discarding it. */
    private fun collect(stream: InputStream): Pair<Thread, StringBuilder> {
        val builder = StringBuilder()
        val reader = BufferedReader(InputStreamReader(stream))
        val thread = Thread {
            runCatching {
                var line: String?
                while (true) {
                    line = reader.readLine() ?: break
                    if (builder.isNotEmpty()) builder.append('\n')
                    builder.append(line)
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        return thread to builder
    }

    private fun execInteractive(command: String): Boolean {
        return try {
            val process = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(process.outputStream)

            os.writeBytes("$command\n")
            os.writeBytes("exit\n")
            os.flush()
            os.close()

            val out = drain(process.inputStream)
            val err = drain(process.errorStream)
            val result = process.waitFor() == 0
            out.join()
            err.join()
            result
        } catch (e: Exception) {
            false
        }
    }

    private fun execSuC(command: String): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val out = drain(process.inputStream)
            val err = drain(process.errorStream)
            val result = process.waitFor() == 0
            out.join()
            err.join()
            result
        } catch (e: Exception) {
            false
        }
    }

    private fun execForOutputInteractive(command: String): String? {
        return try {
            val process = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(process.outputStream)

            os.writeBytes("$command\n")
            os.writeBytes("exit\n")
            os.flush()
            os.close()

            val (outThread, stdout) = collect(process.inputStream)
            val (errThread, stderr) = collect(process.errorStream)
            process.waitFor()
            outThread.join()
            errThread.join()

            val result = buildString {
                if (stdout.isNotBlank()) append(stdout)
                if (stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(stderr)
                }
            }.trim()

            result.ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    private fun execForOutputSuC(command: String): String? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))

            val (outThread, stdout) = collect(process.inputStream)
            val (errThread, stderr) = collect(process.errorStream)
            process.waitFor()
            outThread.join()
            errThread.join()

            val result = buildString {
                if (stdout.isNotBlank()) append(stdout)
                if (stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(stderr)
                }
            }.trim()

            result.ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }
}
