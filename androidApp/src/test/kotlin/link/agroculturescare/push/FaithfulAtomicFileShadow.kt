package link.agroculturescare.push

import android.util.AtomicFile
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Robolectric 4.14 startWrite uses legacy .bak semantics against a modern finishWrite.
 * Even plain "first" -> "second" keeps the old bytes. This test-only shadow models all
 * transaction methods consistently, without changing or relaxing production assertions. */
@Implements(AtomicFile::class)
class FaithfulAtomicFileShadow {
    @RealObject private lateinit var real: AtomicFile
    private val pending get() = File(real.baseFile.path + ".new")
    @Implementation
    fun startWrite(): FileOutputStream {
        real.baseFile.parentFile!!.mkdirs()
        return FileOutputStream(pending)
    }
    @Implementation
    fun finishWrite(stream: FileOutputStream?) {
        if (stream == null) return
        stream.fd.sync()
        stream.close()
        Files.move(pending.toPath(), real.baseFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
    @Implementation
    fun failWrite(stream: FileOutputStream?) { stream?.close(); pending.delete() }
    @Implementation
    fun openRead(): FileInputStream = FileInputStream(real.baseFile)
}
