package earth.terrarium.cloche

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TargetDependencyTests {
    @Test
    fun `both dependency scopes resolve the requested root feature`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'fixture'")
        dir.resolve("build.gradle.kts").writeText("""
            import earth.terrarium.cloche.util.target
            import org.gradle.api.artifacts.ProjectDependency
            import org.gradle.api.attributes.Attribute

            plugins { id("earth.terrarium.cloche") }
            group = "test"
            version = "1"
            cloche.minecraftVersion.set("1.20.1")
            cloche.metadata.modId.set("fixture")
            val a = cloche.fabric("a") { loaderVersion.set("0.16.10") }
            val b = cloche.fabric("b") { loaderVersion.set("0.16.10") }
            for (name in listOf("compileAJava", "compileBJava")) {
                tasks.named<JavaCompile>(name) { options.release.set(17) }
            }
            val probe = Attribute.of("fixture.probe", String::class.java)
            val identity = Attribute.of("earth.terrarium.cloche.target", String::class.java)
            for (name in listOf("a", "b")) {
                configurations.consumable(name + "Probe") {
                    attributes.attribute(probe, "yes")
                    outgoing.capability("test:fixture-" + name + ":1")
                    outgoing.artifact(file(name + ".jar"))
                }
            }
            val requests = mutableListOf<Pair<String, ProjectDependency>>()
            dependencies { requests += "a" to target(a); requests += "b" to target("b") }
            a.dependencies { requests += "b" to target(b); requests += "a" to target("a") }
            tasks.register("verify") {
                doLast {
                    check(requests.size == 4)
                    for ((name, dep) in requests) {
                        check(dep.path == ":" && dep.attributes.getAttribute(identity) == name)
                        val conf = configurations.detachedConfiguration(dep)
                        conf.attributes.attribute(probe, "yes")
                        check(conf.singleFile.name == name + ".jar")
                    }
                }
            }
        """.trimIndent())
        GradleRunner.create().withProjectDir(dir).withPluginClasspath()
            .withArguments("verify", "--offline", "--stacktrace").build()
    }
}
