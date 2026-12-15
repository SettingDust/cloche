package earth.terrarium.cloche.tasks

import net.msrandom.minecraftcodev.core.utils.zipFileSystem
import net.msrandom.minecraftcodev.forge.jarjar.ForgeJarJarRule
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.nio.file.Files
import java.nio.file.Path

/** Resolve libraries embedded in selected mods without changing the published or runtime jars. */
@CacheableTask
abstract class ExtractMixinLibraries : DefaultTask() {
    @get:Classpath abstract val mods: ConfigurableFileCollection
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun extract() {
        val output = destination.get().asFile
        output.mkdirs()
        output.listFiles()?.forEach { Files.delete(it.toPath()) }
        val pending = ArrayDeque<Path>()
        mods.files.forEach { pending.add(it.toPath()) }
        var index = 0
        val rule = ForgeJarJarRule()
        while (pending.isNotEmpty()) {
            zipFileSystem(pending.removeFirst()).use { fs ->
                val root = fs.getPath("/")
                val entries = rule.load(root) ?: return@use
                for (entry in entries.list(root).distinct()) {
                    val library = output.resolve("${(index++).toString().padStart(8, '0')}.jar").toPath()
                    Files.copy(root.resolve(entry), library)
                    pending.add(library)
                }
            }
        }
    }
}
