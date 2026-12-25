package earth.terrarium.cloche

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals

class RemapRegistrationTests {
    @Test
    fun `only linked compilations register late and shared namespaces`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'remap-registration'")
        dir.resolve("build.gradle").writeText("""
            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            def late
            cloche {
                minecraftVersion = '1.20.1'
                metadata.modId = 'fixture'
                common { dependencies { modImplementation(remapFrom('shared')('test:shared:1')) } }
                fabric('alpha') {
                    loaderVersion = '0.16.10'
                    dependencies { handler -> late = handler }
                }
                fabric('beta') {
                    loaderVersion = '0.16.10'
                    dependencies { modImplementation(remapFrom('privateB')('test:beta:1')) }
                }
                fabric('nativeFabric') {
                    minecraftVersion = '26.1.2'
                    loaderVersion = '0.19.2'
                    dependencies { modImplementation(remapFrom('srg')('test:legacy:1')) }
                }
            }
            tasks.withType(JavaCompile).configureEach { options.release.set(17) }
            afterEvaluate { late.modImplementation.add(late.remapFrom('privateA')('test:alpha:1')) }
        """.trimIndent())

        val report = GradleRunner.create().withProjectDir(dir).withPluginClasspath()
            .withArguments("artifactTransforms", "--type", "RemapAction", "--offline", "--console=plain").build().output
        val registrations = report.split(Regex("""(?m)^RemapAction$""")).drop(1).map { transform ->
            val output = transform.substringAfter("To Attributes:").lines().map { it.trim() }
            fun attribute(name: String) = output.single { it.startsWith("- earth.terrarium.cloche.$name ") }
                .substringAfter("=").trim()

            attribute("remap-scope") to attribute("remapSourceNamespace")
        }
        assertEquals(
            mapOf(
                "compilation:alpha" to listOf("intermediary", "privateA", "shared"),
                "compilation:beta" to listOf("intermediary", "privateB", "shared"),
                "compilation:nativeFabric" to listOf("shared", "srg"),
            ),
            registrations.groupBy({ it.first }, { it.second }).mapValues { it.value.sorted() },
            report,
        )
    }
}