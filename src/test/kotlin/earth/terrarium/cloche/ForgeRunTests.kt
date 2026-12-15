package earth.terrarium.cloche

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ForgeRunTests {
    @Test
    fun `standard Forge runs prepare the refmap mapping`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'fixture'")
        dir.resolve("build.gradle").writeText("""
            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            cloche.metadata.modId.set('fixture')
            cloche.minecraftVersion.set('1.20.1')
            cloche.fabric { loaderVersion.set('0.16.14') }
            def target = cloche.forge('forge1201') {
                loaderVersion.set('47.4.29')
            }
            tasks.withType(JavaCompile).configureEach { options.release.set(17) }
            def runsToCheck = []
            target.runs { runs ->
                runsToCheck.add(runs.server.call())
                runsToCheck.add(runs.client.call())
            }
            tasks.register('verifyRuns') {
                doLast {
                    def mapping = tasks.named('generateForge1201McpToSrg').get()
                    runsToCheck.each { run -> assert run.beforeRun.get().contains(mapping) }
                }
            }
        """.trimIndent())
        GradleRunner.create().withProjectDir(dir).withPluginClasspath()
            .withArguments("verifyRuns", "--offline").build()
    }
}
