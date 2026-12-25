package earth.terrarium.cloche

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.jar.JarFile
import kotlin.test.assertEquals

class FabricMetadataTests {
    @Test
    fun `Fabric jar preserves dependency categories and included client mixins`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'fixture'")
        dir.resolve("common.json").writeText("{}")
        dir.resolve("client.json").writeText("""{"client":[]}""")
        dir.resolve("resources").mkdirs()
        dir.resolve("resources/keep.txt").writeText("keep")
        dir.resolve("build.gradle").writeText("""
            import earth.terrarium.cloche.api.metadata.CommonMetadata

            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            cloche.minecraftVersion.set('1.21.1')
            cloche.metadata.modId.set('fixture')
            def target = cloche.fabric { loaderVersion.set('0.16.14') }
            cloche.fabric('other') { loaderVersion.set('0.16.14') }
            target.sourceSet.resources.srcDir('resources')
            tasks.withType(JavaCompile).configureEach { options.release.set(21) }
            target.metadata.dependency { modId.set('needed'); version('1') }
            target.metadata.dependency { modId.set('useful'); type.set(CommonMetadata.Dependency.Type.Recommended); version('2') }
            target.metadata.dependency { modId.set('extra'); type.set(CommonMetadata.Dependency.Type.Suggested) }
            target.metadata.dependency { modId.set('incompatible'); type.set(CommonMetadata.Dependency.Type.Conflicts); version { end.set('3') } }
            target.metadata.dependency { modId.set('broken'); type.set(CommonMetadata.Dependency.Type.Breaks) }
            def mode = providers.gradleProperty('mixinMode').get()
            if (mode != 'empty') target.mixins.from('common.json')
            target.includedClient.configure { included ->
                if (mode == 'both') included.mixins.from('common.json', 'client.json')
            }
            tasks.named(target.sourceSet.jarTaskName) {
                destinationDirectory.set(layout.buildDirectory.dir('fixture'))
                archiveFileName.set('fixture.jar')
            }
        """.trimIndent())

        fun checkJar(mode: String, expectedMixins: String, vararg files: String) {
            GradleRunner.create().withProjectDir(dir).withPluginClasspath()
                .withArguments("fabricJar", "-x", "compileFabricJava", "--offline", "-PmixinMode=$mode").build()

            JarFile(dir.resolve("build/fixture/fixture.jar")).use { jar ->
                fun read(name: String) = jar.getInputStream(jar.getJarEntry(name)).bufferedReader().use { it.readText() }
                val metadata = Json.parseToJsonElement(read("fabric.mod.json")).jsonObject
                assertEquals("keep", read("keep.txt"))
                assertEquals(">=1", metadata.getValue("depends").jsonObject.getValue("needed").jsonPrimitive.content)
                assertEquals(Json.parseToJsonElement("""{"useful":">=2"}"""), metadata["recommends"])
                assertEquals(Json.parseToJsonElement("""{"extra":"*"}"""), metadata["suggests"])
                assertEquals(Json.parseToJsonElement("""{"incompatible":"<3"}"""), metadata["conflicts"])
                assertEquals(Json.parseToJsonElement("""{"broken":"*"}"""), metadata["breaks"])

                assertEquals(Json.parseToJsonElement(expectedMixins).jsonArray, metadata["mixins"]?.jsonArray.orEmpty())
                val configs = jar.entries().asSequence().map { it.name }.filter { it == "common.json" || it == "client.json" }
                assertEquals(files.sorted(), configs.sorted().toList())
                for (name in files) {
                    assertEquals(dir.resolve(name).readText(), read(name))
                }
            }
        }

        // Keep both input files on disk and reuse the same outputs without cleaning.
        checkJar(
            "both",
            """[{"config":"common.json"},{"config":"client.json","environment":"client"}]""",
            "common.json",
            "client.json",
        )
        checkJar("common", """[{"config":"common.json"}]""", "common.json")
        checkJar("empty", "[]")
    }
}
