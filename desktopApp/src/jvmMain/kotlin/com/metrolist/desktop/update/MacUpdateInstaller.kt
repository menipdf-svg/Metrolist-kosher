/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.update

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Replaces the running macOS app bundle with the one inside a downloaded DMG and opens it again. */
internal object MacUpdateInstaller {
    /** The `.app` the running process was started from, or null when it was not started from a bundle. */
    fun runningBundle(command: String? = ProcessHandle.current().info().command().orElse(null)): Path? {
        var current: Path? = command?.let { Path.of(it) }
        while (current != null) {
            if (current.fileName?.toString()?.endsWith(".app") == true) return current
            current = current.parent
        }
        return null
    }

    /** Whether the bundle's folder can be written, which replacing the bundle needs. */
    fun canReplace(bundle: Path): Boolean = bundle.parent?.let(Files::isWritable) == true

    /**
     * Copies the app out of [dmg], then starts a detached script that waits for this process to exit, swaps the bundle
     * and opens it. The old bundle is only removed once the new one is in place.
     */
    fun stageAndRelaunch(
        dmg: Path,
        bundle: Path,
        pid: Long,
    ) {
        val work = Files.createTempDirectory("ytkosher-update")
        val mountPoint = work.resolve("mount")
        Files.createDirectories(mountPoint)
        run("/usr/bin/hdiutil", "attach", "-nobrowse", "-readonly", "-noverify", "-mountpoint", mountPoint.toString(), dmg.toString())
        val staged = work.resolve("staged.app")
        try {
            val app =
                checkNotNull(
                    mountPoint.listDirectoryEntries().firstOrNull { it.name.endsWith(".app") && it.isDirectory() },
                ) { "The update image does not contain an app" }
            run("/usr/bin/ditto", app.toString(), staged.toString())
        } finally {
            runCatching { run("/usr/bin/hdiutil", "detach", "-quiet", mountPoint.toString()) }
        }
        val script = work.resolve("replace.sh")
        Files.writeString(script, REPLACE_SCRIPT)
        ProcessBuilder("/bin/bash", script.toString())
            .apply {
                environment()["YT_PID"] = pid.toString()
                environment()["YT_TARGET"] = bundle.toString()
                environment()["YT_STAGED"] = staged.toString()
                environment()["YT_WORK"] = work.toString()
                redirectErrorStream(true)
                redirectOutput(ProcessBuilder.Redirect.DISCARD)
            }.start()
    }

    private fun run(vararg command: String) {
        val process =
            ProcessBuilder(*command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        check(process.waitFor() == 0) { "${command.first()} failed" }
    }

    private val REPLACE_SCRIPT = """#!/bin/bash
while kill -0 "${'$'}YT_PID" 2>/dev/null; do sleep 0.5; done
NEW="${'$'}YT_TARGET.new"
OLD="${'$'}YT_TARGET.old"
rm -rf "${'$'}NEW" "${'$'}OLD"
if ditto "${'$'}YT_STAGED" "${'$'}NEW" && mv "${'$'}YT_TARGET" "${'$'}OLD" && mv "${'$'}NEW" "${'$'}YT_TARGET"; then
  rm -rf "${'$'}OLD"
  xattr -cr "${'$'}YT_TARGET"
else
  if [ -e "${'$'}OLD" ] && [ ! -e "${'$'}YT_TARGET" ]; then mv "${'$'}OLD" "${'$'}YT_TARGET"; fi
  rm -rf "${'$'}NEW"
fi
open "${'$'}YT_TARGET"
rm -rf "${'$'}YT_WORK"
"""
}
