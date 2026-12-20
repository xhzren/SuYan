package cn.lumina.player

import android.os.Process
import java.util.concurrent.TimeUnit

// Only called from the GL thread in the explicitly selected Root mode.
// Numeric IDs come from the kernel. No package, path or user input from the UI.
internal object RenderPriority {
    fun request(report:(Boolean)->Unit) {
        val tid=Process.myTid()
        val pid=Process.myPid()
        val uid=Process.myUid()
        val before=Process.getThreadPriority(tid)
        if(before<=-4){report(true);return}
        Thread({
            val ok=runCatching {
                val command="test -d /proc/$pid/task/$tid && "+
                    "grep -q '^Uid:[[:space:]]*$uid[[:space:]]' /proc/$pid/task/$tid/status && "+
                    "/system/bin/renice -n -4 -p $tid"
                val child=ProcessBuilder("su","-c",command).redirectErrorStream(true).start()
                try {
                    child.outputStream.close()
                    child.waitFor(15,TimeUnit.SECONDS) && child.exitValue()==0 &&
                        Process.getThreadPriority(tid)<before
                } finally {
                    if(child.isAlive)child.destroyForcibly()
                    child.inputStream.close()
                }
            }.getOrDefault(false)
            report(ok)
        },"LuminaPriority").start()
    }
}
