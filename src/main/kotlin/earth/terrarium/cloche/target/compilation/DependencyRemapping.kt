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
import org.gradle.api.artifacts.transform.InputArtifact
import org.gradle.api.artifacts.transform.TransformAction
import org.gradle.api.artifacts.transform.TransformOutputs
import org.gradle.api.artifacts.transform.TransformParameters
import org.gradle.api.artifacts.transform.TransformSpec
import org.gradle.api.attributes.AttributeContainer
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.kotlin.dsl.registerTransform
import org.gradle.work.DisableCachingByDefault
import java.io.IOException
import kotlin.io.path.reader

// A mixed classpath must reach the same transform stage without rewriting native jars.
@DisableCachingByDefault(because = "Returns the original artifact without producing a copy")
internal abstract class NativeDependency : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val input: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        outputs.file(input.get().asFile)
    }
}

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
        val selectedNamespaces = linkedMapOf<ModuleComponentIdentifier, String>()
        val mappingOutput = info.target.loadMappingsTask.flatMap(LoadMappings::output)
        for (name in classpaths) {
            collectSelectedRemapRequests(project.configurations.getByName(name), selectedNamespaces)
        }

        val mappings = validateMappings(mappingOutput, selectedNamespaces)
        project.afterEvaluate { registerTransforms(mappings) }
        wireRemapClasspaths()
    }

    private fun registerTransforms(mappings: Provider<RegularFile>) {
        // The default is lazy and remapFrom declarations can still arrive after evaluation.
        val defaultNamespace = namespace.get()
        if (defaultNamespace.isNotEmpty()) registerRemapTransform(defaultNamespace, mappings)
        var nativeRegistered = false
        compilation.remapNamespaces.all {
            if (defaultNamespace.isEmpty() && !nativeRegistered) {
                project.dependencies.registerTransform(NativeDependency::class) { route(defaultNamespace) }
                nativeRegistered = true
            }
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

        val remapped = namespace.map { it.isNotEmpty() || compilation.remapNamespaces.isNotEmpty() }
        compilation.remapClasspathConfiguration.lockDeclarationsBeforeResolve()
        val scope = remapped.map { if (it) remapScope else RAW_REMAP_SCOPE }

        val minecraftBuildDependenciesHolder: Configuration =
            project.configurations.detachedConfiguration(
                project.dependencies.create(
                    project.files().builtBy(info.intermediaryMinecraftClasspath),
                ),
                project.dependencies.create(
                    project.files().builtBy(remapped.map { enabled ->
                        if (enabled) listOf(compilation.target.additionalRemapClasspath, info.target.loadMappingsTask) else emptyList()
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

    private fun TransformSpec<*>.route(sourceNamespace: String) {
        fun AttributeContainer.endpoint(scope: String, resolved: Boolean) {
            attribute(REMAP_SCOPE, scope)
            attribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE, sourceNamespace)
            attribute(MIXIN_STATE_ATTRIBUTE, RAW_MIXIN_STATE)
            attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ArtifactTypeDefinition.JAR_TYPE)
            attribute(REMAPPED_ATTRIBUTE, resolved)
            compilation.baseAttributes(this)
        }

        from.endpoint(RAW_REMAP_SCOPE, false)
        to.endpoint(remapScope, true)
    }

    private fun registerRemapTransform(
        sourceNamespace: String,
        validatedMappingOutput: Provider<RegularFile>,
    ) {
        project.dependencies.registerTransform(RemapAction::class) {
            val extra = compilation.target.additionalRemapClasspath
            route(sourceNamespace)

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
    selectedNamespaces: MutableMap<ModuleComponentIdentifier, String>,
) {
    configuration.incoming.afterResolve {
        configuration.incoming.resolutionResult.allDependencies
            .filterIsInstance<ResolvedDependencyResult>()
            .forEach { dependency ->
                val request = dependency.requested
                val sourceNamespace = request.attributes.getAttribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE)
                    ?: return@forEach
                val component = dependency.selected.id
                check(component is ModuleComponentIdentifier) {
                    "remapFrom(\"$sourceNamespace\") requires an external module on ${configuration.name}: " +
                        "${request.displayName} resolved to ${component.displayName}"
                }
                val previous = selectedNamespaces.putIfAbsent(component, sourceNamespace)
                check(previous == null || previous == sourceNamespace) {
                    "Conflicting remapFrom namespaces for selected external component ${component.displayName}: $previous, $sourceNamespace"
                }
            }
    }
}

private fun validateMappings(
    mappingsFile: Provider<RegularFile>,
    selectedNamespaces: Map<ModuleComponentIdentifier, String>,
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
            "Missing remap mapping path for selected dependency/artifact ${component.displayName}: " +
                "$sourceNamespace -> $targetNamespace; mapping artifact $mappingPath; " +
                "cause: mapping does not declare both namespaces"
        }
    }

    mappings
}
