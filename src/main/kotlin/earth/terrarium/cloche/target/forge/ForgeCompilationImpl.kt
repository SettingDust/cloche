package earth.terrarium.cloche.target.forge

import earth.terrarium.cloche.NO_NAME_MAPPING_ATTRIBUTE
import earth.terrarium.cloche.api.attributes.IncludeTransformationStateAttribute
import earth.terrarium.cloche.api.attributes.ModDistribution
import earth.terrarium.cloche.api.target.compilation.ForgeCompilation
import earth.terrarium.cloche.util.withIdeaModule
import earth.terrarium.cloche.target.compilation.GamePart
import earth.terrarium.cloche.target.compilation.GameShards
import earth.terrarium.cloche.target.compilation.TargetCompilation
import earth.terrarium.cloche.target.compilation.TargetCompilationInfo
import earth.terrarium.cloche.target.addCollectedDependencies
import earth.terrarium.cloche.target.forge.lex.ForgeTargetImpl
import earth.terrarium.cloche.tasks.GenerateForgeModsToml
import earth.terrarium.cloche.tasks.data.MetadataFileProvider
import net.msrandom.minecraftcodev.core.MinecraftOperatingSystemAttribute
import net.msrandom.minecraftcodev.core.operatingSystemName
import net.msrandom.minecraftcodev.core.utils.lowerCamelCaseGradleName
import net.msrandom.minecraftcodev.forge.task.GenerateForgeClientExtra
import net.msrandom.minecraftcodev.forge.task.JarJar
import net.msrandom.minecraftcodev.runs.task.WriteClasspathFile
import net.peanuuutz.tomlkt.TomlTable
import org.gradle.api.Action
import org.gradle.api.attributes.Usage
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import javax.inject.Inject

internal class ForgeCompilationInfo(
    name: String,
    target: ForgeLikeTargetImpl,
    intermediaryMinecraftClasspath: FileCollection,
    namedGames: GameShards.Joined<Provider<RegularFile>>,
    primaryGame: Provider<GamePart>,
    preapplicationSide: Provider<String>,
    data: Boolean,
    test: Boolean,
    providerFactory: ProviderFactory,
) : TargetCompilationInfo<ForgeLikeTargetImpl>(
    name,
    target,
    intermediaryMinecraftClasspath,
    namedGames,
    primaryGame,
    emptyMap(),
    providerFactory.provider { emptyList() },
    providerFactory.provider { ModDistribution.client },
    data,
    test,
    IncludeTransformationStateAttribute.None,
    JarJar::class.java,
    target.project.files(),
    preapplicationSide,
)

internal abstract class ForgeCompilationImpl @Inject constructor(info: ForgeCompilationInfo) : TargetCompilation<ForgeLikeTargetImpl>(info), ForgeCompilation {
    private val legacyClasspathConfiguration = project.configurations.register(lowerCamelCaseGradleName(target.featureName, featureName, "legacyClasspath")) {
        addCollectedDependencies(legacyClasspath)

        attributes.attribute(
            MinecraftOperatingSystemAttribute.attribute,
            objectFactory.named(operatingSystemName()),
        )

        attributes.attribute(Usage.USAGE_ATTRIBUTE, objectFactory.named(Usage.JAVA_RUNTIME))

        this@ForgeCompilationImpl.resolvableAttributes(attributes)

        if (target is ForgeTargetImpl) {
            // Bootstrap and legacy classpaths must resolve the same fmlloader artifact.
            attributes.attribute(NO_NAME_MAPPING_ATTRIBUTE, true)
        }

        isCanBeConsumed = false

        shouldResolveConsistentlyWith(project.configurations.getByName(sourceSet.runtimeClasspathConfigurationName))

        extendsFrom(target.minecraftLibrariesConfiguration)
    }

    internal val writeLegacyClasspath = project.tasks.register<WriteClasspathFile>(
        lowerCamelCaseGradleName("write", target.featureName, featureName, "legacyClasspath"),
    ) {
        if (target is ForgeTargetImpl) {
            // Userdev takes the first forge-<version> match and then adds client-extra separately.
            classpath.from(finalMinecraftFile)
        }

        classpath.from(target.generateClientExtra.flatMap(GenerateForgeClientExtra::outputFile))
        classpath.from(legacyClasspathConfiguration)
    }

    override val generateMetadataTask = project.tasks.register<GenerateForgeModsToml>(
        lowerCamelCaseGradleName("generate", target.featureName, featureName, "modsToml"),
    ) {
        metadata.set(target.metadata)
        loaderName.set(target.loaderName)

        if (target is ForgeTargetImpl) {
            neoforge.set(false)

            loaderDependencyVersion.set(
                target.metadata.loaderVersion.orElse(target.loaderVersion.map {
                    target.loaderVersionRange(it.substringBefore('.'))
                }),
            )

            output.set(metadataDirectory.map {
                it.dir("META-INF").file("mods.toml")
            })
        } else {
            neoforge.set(true)

            loaderDependencyVersion.set(target.metadata.loaderVersion.orElse(target.loaderVersionRange("1")))

            output.set(metadataDirectory.map {
                it.dir("META-INF").file("neoforge.mods.toml")
            })

            mixinConfigs.from(mixins)
        }
    }

    init {
        project.withIdeaModule(sourceSet) {
            it.resourceDirs.add(metadataDirectory.get().asFile)
        }
    }

    override fun withMetadataToml(action: Action<MetadataFileProvider<TomlTable>>) = generateMetadataTask.configure {
        withToml(action)
    }
}
