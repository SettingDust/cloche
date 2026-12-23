package earth.terrarium.cloche

import earth.terrarium.cloche.tasks.data.ForgeMods
import earth.terrarium.cloche.tasks.data.NeoForgeMods
import earth.terrarium.cloche.tasks.data.decodeFromStream
import earth.terrarium.cloche.tasks.data.toml
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals

class ForgeMetadataTests {
    @Test
    fun `NeoForge supports mod list images alongside the legacy logo`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'images'")
        dir.resolve("build.gradle").writeText("""
            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            cloche.minecraftVersion.set('1.21.1')
            cloche.metadata.modId.set('images')
            cloche.metadata.icon.set('logo.png')
            def forge = cloche.forge { loaderVersion.set('52.0.1') }
            def neo = cloche.neoforge { loaderVersion.set('21.1.1') }
            tasks.withType(JavaCompile).configureEach { options.release.set(21) }
            [forge, neo].each { target ->
                target.metadata.iconFile.set(providers.gradleProperty('image'))
                target.metadata.bannerFile.set('mod/images#banner.png')
                target.metadata.iconBlur.set(false)
            }
        """.trimIndent())
        val runner = GradleRunner.create().withProjectDir(dir).withPluginClasspath()
        val tasks = listOf("generateForgeModsToml", "generateNeoforgeModsToml", "--offline")
        runner.withArguments(tasks).build()
        fun output(name: String) = dir.resolve("build").walk().single { it.name == name }
        fun neo() = output("neoforge.mods.toml").inputStream().use {
            toml.decodeFromStream<NeoForgeMods>(it).mods.single()
        }
        val forge = output("mods.toml").inputStream().use { toml.decodeFromStream<ForgeMods>(it).mods.single() }
        assertEquals("logo.png", forge.logoFile)
        assertEquals(null, forge.iconFile)
        assertEquals(null, forge.bannerFile)
        assertEquals(null, forge.iconBlur)
        assertEquals(forge.copy(iconFile = "logo.png", bannerFile = "mod/images#banner.png", iconBlur = false), neo())

        runner.withArguments(tasks + "-Pimage=images:textures/icon.png").build()
        assertEquals("images:textures/icon.png", neo().iconFile)
        assertEquals("logo.png", neo().logoFile)
    }

    @Test
    fun `Forge and NeoForge emit Maven version ranges`(@TempDir dir: File) {
        dir.resolve("settings.gradle").writeText("rootProject.name = 'fixture'")
        dir.resolve("build.gradle").writeText("""
            plugins { id 'earth.terrarium.cloche' }
            group = 'test'
            version = '1'
            cloche.minecraftVersion.set('1.21.1')
            cloche.metadata.modId.set('fixture')
            def forge = cloche.forge { loaderVersion.set('52.0.1') }
            def neo = cloche.neoforge { loaderVersion.set('21.1.1') }
            tasks.withType(JavaCompile).configureEach { options.release.set(21) }
            [forge, neo].each { target ->
                target.metadata.dependency {
                    modId.set('minecraft')
                    version { start.set('1.21.1'); end.set('1.21.1'); endExclusive.set(false) }
                }
                target.metadata.dependency {
                    modId.set('bounded')
                    version { start.set('1'); end.set('2') }
                }
                target.metadata.dependency { modId.set('minimum'); version('3') }
                target.metadata.dependency {
                    modId.set('maximum')
                    version { end.set('4'); startInclusive.set(false); endExclusive.set(false) }
                }
                target.metadata.dependency { modId.set('anyversion') }
            }
        """.trimIndent())
        GradleRunner.create().withProjectDir(dir).withPluginClasspath()
            .withArguments("generateForgeModsToml", "generateNeoforgeModsToml", "--offline").build()

        for (name in listOf("mods.toml", "neoforge.mods.toml")) {
            val file = dir.resolve("build").walk().single { it.name == name }
            val imageKeys = setOf("logoFile", "iconFile", "bannerFile", "iconBlur")
            assertEquals(emptyList(), file.readLines().map { it.substringBefore('=').trim() }.filter { it in imageKeys }, name)
            val ranges = file.readLines().filter { it.trimStart().startsWith("versionRange") }
                .map { it.substringAfter('=').trim().trim('"') }
            assertEquals(listOf("[1.21.1]", "[1,2)", "[3,)", "(,4]", "[0,)"), ranges, name)
        }
    }
}
