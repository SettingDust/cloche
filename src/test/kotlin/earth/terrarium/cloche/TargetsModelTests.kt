package earth.terrarium.cloche

import earth.terrarium.cloche.model.Target
import earth.terrarium.cloche.model.TargetsModel
import earth.terrarium.cloche.model.TargetsModelImpl
import earth.terrarium.cloche.model.TargetsModelImpl.Common
import earth.terrarium.cloche.model.TargetsModelImpl.Platform
import earth.terrarium.cloche.model.TargetsModelImpl.Snapshot
import org.gradle.testkit.runner.GradleRunner
import org.gradle.tooling.internal.adapter.ProtocolToModelAdapter
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class TargetsModelTests {
    // Request a different interface so Gradle must adapt the provider instead of returning it directly.
    interface ToolingView : TargetsModel

    @Test
    fun `flat transport restores shared nodes through Gradle tooling getters`() {
        val model = TargetsModelImpl(Snapshot(
            listOf(
                Common("shared", "sharedMain", listOf("base"), listOf(""), listOf("fabric"), listOf("1.20.1")),
                Common("base", "main", emptyList(), listOf("b", ""), listOf("forge", "fabric"), listOf("1.20.1")),
            ),
            listOf(
                Platform(null, "fabricMain", listOf("shared"), "fabric", "1.20.1"),
                Platform("b", "forgeMain", listOf("base"), "forge", "1.20.1"),
            ),
        ))
        val legacy = TargetsModelImpl(model.commons, model.targets)
        assertSame(model.commons.first(), legacy.commons.first())
        for (original in listOf(model, legacy)) {
            val bytes = ByteArrayOutputStream()
            object : ObjectOutputStream(bytes) {
                init { enableReplaceObject(true) }

                override fun replaceObject(obj: Any?): Any? {
                    check(obj !is Target) { "Tooling transport included a linked target" }
                    return obj
                }
            }.use { it.writeObject(original) }

            val copy = ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() }
            val view = ProtocolToModelAdapter().adapt(ToolingView::class.java, copy)
            val (fabric, forge) = view.targets
            val (shared, base) = view.commons
            assertNull(fabric.name)
            assertSame(shared, fabric.dependencies.single())
            assertSame(base, shared.dependencies.single())
            assertSame(base, forge.dependencies.single())
            assertSame(fabric, shared.dependants.single())
            assertSame(forge, base.dependants.first())
            assertSame(fabric, base.dependants.last())
            assertEquals(original.commons, view.commons)
            assertEquals(original.targets, view.targets)
        }
    }

    @Test
    fun `tooling model round trip preserves common and platform links`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'model-fixture'")
        dir.resolve("build.gradle").writeText("""
            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            cloche {
                minecraftVersion = '1.20.1'
                metadata.modId = 'fixture'
                common {}
                fabric('a') { loaderVersion = '0.16.10' }
                fabric('b') { loaderVersion = '0.16.10' }
            }
            ['compileAJava', 'compileBJava'].each { name ->
                tasks.named(name) { options.release = 17 }
            }
            tasks.register('verifyModel') {
                doLast {
                    def key = 'earth.terrarium.cloche.model.TargetsModel'
                    def registry = project.services.get(org.gradle.tooling.provider.model.ToolingModelBuilderRegistry)
                    def model = registry.getBuilder(key).buildAll(key, project)
                    def bytes = new ByteArrayOutputStream()
                    bytes.withObjectOutputStream { it.writeObject(model) }
                    def copy = new ByteArrayInputStream(bytes.toByteArray()).withObjectInputStream(model.class.classLoader) { it.readObject() }
                    assert copy.commons.size() == 1
                    assert copy.targets.size() == 2
                    assert copy.commons == model.commons
                    assert copy.targets == model.targets
                    assert copy.targets.toSet().size() == 2
                    copy.commons.toString() // Rendering the cyclic graph must terminate.
                    copy.targets.each { target ->
                        assert target.dependencies.size() == 1
                        assert target.dependencies.first().is(copy.commons.first())
                        assert copy.commons.first().dependants.any { it.is(target) }
                    }
                }
            }
        """.trimIndent())
        GradleRunner.create().withProjectDir(dir).withPluginClasspath()
            .withArguments("verifyModel", "--offline", "--stacktrace").build()
    }
}
