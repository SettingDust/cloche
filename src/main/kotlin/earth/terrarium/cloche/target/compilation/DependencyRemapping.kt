package earth.terrarium.cloche.target.compilation

import earth.terrarium.cloche.MOD_CLASSPATH_PREFERABLE_ATTRIBUTE
import earth.terrarium.cloche.REMAPPED_ATTRIBUTE
import earth.terrarium.cloche.REMAP_SOURCE_NAMESPACE_ATTRIBUTE
import earth.terrarium.cloche.api.attributes.IncludeTransformationStateAttribute
import earth.terrarium.cloche.api.attributes.MappingNamespaces
import net.msrandom.minecraftcodev.core.utils.getGlobalCacheDirectory
import net.msrandom.minecraftcodev.remapper.RemapAction
import net.msrandom.minecraftcodev.remapper.task.LoadMappings
import net.fabricmc.mappingio.format.tiny.Tiny2FileReader
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.registerTransform
import java.io.IOException
import kotlin.io.path.reader

internal class DependencyRemapping(
    private val compilation: TargetCompilation<*>,
    private val info: TargetCompilationInfo<*>,
) {
    private val project = compilation.project
    private val compileName = compilation.sourceSet.compileClasspathConfigurationName
    private val runtimeName = compilation.sourceSet.runtimeClasspathConfigurationName
    private val classpaths = listOf(compileName, runtimeName)
    private val remapScope = "compilation:${compilation.sourceSet.name}"
    private val namespace = info.target.modRemapNamespace

    fun configure() {
        // Both classpaths must agree on the namespace for each selected module.
        val selectedNamespaces = linkedMapOf<String, String>()
        val mappingOutput = info.target.loadMappingsTask.flatMap(LoadMappings::output)
        for (name in classpaths) {
            collectSelectedRemapRequests(project.configurations.getByName(name), namespace, selectedNamespaces)
        }

        val mappings = validateMappings(mappingOutput, selectedNamespaces)
        project.afterEvaluate { registerTransforms(mappings) }
        wireRemapClasspaths()
    }

    private fun registerTransforms(mappings: Provider<RegularFile>) {
        // The default is lazy and remapFrom declarations can still arrive after evaluation.
        val defaultNamespace = namespace.get()
        if (defaultNamespace.isEmpty()) return

        registerRemapTransform(defaultNamespace, mappings)
        compilation.remapNamespaces.all {
            if (this != defaultNamespace) registerRemapTransform(this, mappings)
        }
    }

    private fun wireRemapClasspaths() {
        fun Configuration.lockDeclarationsBeforeResolve() {
            val configurationName = name
            incoming.beforeResolve {
                compilation.dependencyHandler.lockRemapSourceNamespaceDeclarations(compilation.toString(), configurationName)
            }
        }

        val remapped = namespace.map(String::isNotEmpty)
        compilation.remapClasspathConfiguration.lockDeclarationsBeforeResolve()
        val scope = project.provider { if (remapped.get()) remapScope else RAW_REMAP_SCOPE }

        val minecraftBuildDependenciesHolder: Configuration =
            project.configurations.detachedConfiguration(
                project.dependencies.create(
                    project.files().builtBy(info.intermediaryMinecraftClasspath),
                ),
                project.dependencies.create(
                    project.files().builtBy(namespace.map { sourceNamespace ->
                        if (sourceNamespace.isEmpty()) emptyList() else listOf(compilation.target.additionalRemapClasspath)
                    }),
                ),
            )

        for (name in classpaths) {
            project.configurations.named(name) {
                lockDeclarationsBeforeResolve()
                attributes.attributeProvider(REMAP_SOURCE_NAMESPACE_ATTRIBUTE, namespace)
                attributes.attribute(MOD_CLASSPATH_PREFERABLE_ATTRIBUTE, true)
                attributes.attributeProvider(REMAPPED_ATTRIBUTE, remapped)
                attributes.attributeProvider(REMAP_SCOPE, scope)
                attributes.attribute(IncludeTransformationStateAttribute.ATTRIBUTE, info.includeState)

                extendsFrom(compilation.target.mappingsBuildDependenciesHolder, minecraftBuildDependenciesHolder)
            }
        }
    }

    private fun registerRemapTransform(
        sourceNamespace: String,
        validatedMappingOutput: Provider<RegularFile>,
    ) {
        project.dependencies.registerTransform(RemapAction::class) {
            val extra = compilation.target.additionalRemapClasspath
            // Supplemental files belong to the target; ordinary lookup files belong to the compilation.
            from.attribute(REMAP_SCOPE, RAW_REMAP_SCOPE)
            to.attribute(REMAP_SCOPE, remapScope)
            // Gradle derives @InputArtifactDependencies from `from`; transitive remap inputs must stay raw too.
            from
                .attribute(MIXIN_STATE_ATTRIBUTE, RAW_MIXIN_STATE)
                .attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE)
                .attribute(REMAPPED_ATTRIBUTE, false)

            to
                .attribute(MIXIN_STATE_ATTRIBUTE, RAW_MIXIN_STATE)
                .attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE)
                .attribute(REMAPPED_ATTRIBUTE, true)

            from.attribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE, sourceNamespace)
            to.attribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE, sourceNamespace)

            // TODO Is the usage of the base attributes correct here?
            compilation.baseAttributes(from)
            compilation.baseAttributes(to)

            parameters {
                // One transform output is shared, so ordinary analysis context is the compile/runtime union.
                val compileClasspath =
                    project.getUnmappedClasspath(compilation.compileConfiguration)

                val runtimeClasspath =
                    project.getUnmappedClasspath(project.configurations.named(runtimeName))

                val nonModCompileClasspath =
                    project.getNonModFiles(compileName)

                val nonModRuntimeClasspath =
                    project.getNonModFiles(runtimeName)

                val modCompileClasspath =
                    project.getUnmappedModFiles(compileName)

                val modRuntimeClasspath =
                    project.getUnmappedModFiles(runtimeName)

                mappings.set(validatedMappingOutput)
                cacheDirectory.set(getGlobalCacheDirectory(project))

                this.sourceNamespace.set(sourceNamespace)
                targetNamespace.set(MappingNamespaces.NAMED)

                extraClasspath.from(info.intermediaryMinecraftClasspath)
                extraClasspath.from(compileClasspath)
                extraClasspath.from(runtimeClasspath)
                extraClasspath.from(extra)
                extraClasspath.from(compilation.remapClasspathConfiguration)

                nonModFiles.from(nonModCompileClasspath)
                nonModFiles.from(nonModRuntimeClasspath)

                modFiles.from(modCompileClasspath)
                modFiles.from(modRuntimeClasspath)
            }
        }
    }
}

private fun Project.getUnmappedModFiles(configurationName: String) =
    getRawRoleFiles(configurationName, resolvableModConfigurationName(configurationName), unmapped = true)

private fun Project.getNonModFiles(configurationName: String) =
    getRawRoleFiles(configurationName, resolvableNonModConfigurationName(configurationName), unmapped = true)

private fun collectSelectedRemapRequests(
    configuration: Configuration,
    defaultNamespace: Provider<String>,
    selectedNamespaces: MutableMap<String, String>,
) {
    configuration.incoming.afterResolve {
        configuration.incoming.resolutionResult.allDependencies
            .asSequence()
            .filterIsInstance<ResolvedDependencyResult>()
            .mapNotNull { dependency ->
                val sourceNamespace = dependency.requested.attributes
                    .getAttribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE)
                    ?: return@mapNotNull null
                val selected = dependency.selected
                check(defaultNamespace.get().isNotEmpty()) {
                    "Cannot remapFrom($sourceNamespace) for ${selected.id} on ${configuration.name}: dependency remapping is disabled"
                }
                if (selected.id is ModuleComponentIdentifier) {
                    selected.id.displayName to sourceNamespace
                } else {
                    null
                }
            }
            .forEach { (component, sourceNamespace) ->
                val previous = selectedNamespaces.putIfAbsent(component, sourceNamespace)
                check(previous == null || previous == sourceNamespace) {
                    "Conflicting remapFrom namespaces for selected external component $component: $previous, $sourceNamespace"
                }
            }
    }
}

private fun validateMappings(
    mappingsFile: Provider<RegularFile>,
    selectedNamespaces: Map<String, String>,
): Provider<RegularFile> = mappingsFile.map { mappings ->
    if (selectedNamespaces.isEmpty()) {
        return@map mappings
    }

    val mappingPath = mappings.asFile.toPath()
    val namespaces = try {
        mappingPath.reader().use(Tiny2FileReader::getNamespaces)
    } catch (cause: IOException) {
        throw IllegalStateException(
            "Unable to validate remap mappings: mapping artifact $mappingPath; cause: ${cause.message}",
            cause,
        )
    }

    val targetNamespace = MappingNamespaces.NAMED
    selectedNamespaces.forEach { (component, sourceNamespace) ->
        check(sourceNamespace in namespaces && targetNamespace in namespaces) {
            "Missing remap mapping path for selected dependency/artifact $component: " +
                "$sourceNamespace -> $targetNamespace; mapping artifact $mappingPath; " +
                "cause: mapping does not declare both namespaces"
        }
    }

    mappings
}
