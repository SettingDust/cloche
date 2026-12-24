package earth.terrarium.cloche.api.target.compilation

import earth.terrarium.cloche.REMAP_SOURCE_NAMESPACE_ATTRIBUTE
import earth.terrarium.cloche.api.attributes.IncludeTransformationStateAttribute
import earth.terrarium.cloche.api.target.MinecraftTarget
import org.gradle.api.file.FileCollection
import earth.terrarium.cloche.target.compilation.IncludeTargets
import org.gradle.api.artifacts.Dependency
import earth.terrarium.cloche.api.attributes.MappingNamespaces
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.ModuleDependency
import org.gradle.api.artifacts.dsl.DependencyCollector
import org.gradle.api.artifacts.dsl.DependencyModifier
import org.gradle.api.plugins.jvm.JvmComponentDependencies
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.newInstance
import javax.inject.Inject

@Suppress("UnstableApiUsage")
abstract class ClocheDependencyHandler @Inject constructor(private val minecraftVersion: Provider<String>) : CompilationDependencies {

    internal abstract class IncludeCollectors {
        abstract val ordinary: DependencyCollector
        abstract val generated: DependencyCollector
    }

    private val includeCollectors = objectFactory.newInstance<IncludeCollectors>()
    internal val ordinaryInclude: DependencyCollector get() = includeCollectors.ordinary
    internal val includeTargets = IncludeTargets().apply {
        all { includeCollectors.generated.add(it.request.map { request -> request.dependency }) }
    }

    override val include: DependencyCollector = object : DependencyCollector by ordinaryInclude {
        override fun getDependencies(): Provider<Set<Dependency>> =
            ordinaryInclude.dependencies.zip(includeCollectors.generated.dependencies) { ordinary, generated -> ordinary + generated }
    }

    internal abstract val remapInputs: DependencyCollector
    internal lateinit var registerRemapNamespace: (String) -> Unit

    private val remapSourceNamespaceDeclarations = linkedSetOf<String>()
    private var remapSourceNamespaceDeclarationLock: RemapSourceNamespaceDeclarationLock? = null

    internal fun lockRemapSourceNamespaceDeclarations(compilationName: String, configurationName: String) {
        if (remapSourceNamespaceDeclarationLock == null) {
            remapSourceNamespaceDeclarationLock = RemapSourceNamespaceDeclarationLock(compilationName, configurationName)
        }
    }

    private fun recordRemapSourceNamespace(sourceNamespace: String) {
        if (sourceNamespace in remapSourceNamespaceDeclarations) {
            return
        }

        val lock = remapSourceNamespaceDeclarationLock
        if (lock != null) {
            error(
                "Cannot declare remapFrom(\"$sourceNamespace\") for Compilation ${lock.compilationName} " +
                    "after related configuration ${lock.configurationName} has begun resolving"
            )
        }

        remapSourceNamespaceDeclarations.add(sourceNamespace)
        registerRemapNamespace(sourceNamespace)
    }

    private data class RemapSourceNamespaceDeclarationLock(
        val compilationName: String,
        val configurationName: String,
    )

    override fun remapFrom(sourceNamespace: String): DependencyModifier {
        require(sourceNamespace.isNotBlank()) {
            "remapFrom source namespace must not be blank"
        }
        require(sourceNamespace != MappingNamespaces.NAMED) {
            "remapFrom(\"named\") is a no-op; declare the dependency without remapFrom instead"
        }

        return objectFactory.newInstance<RemapSourceNamespaceDependencyModifier>(sourceNamespace, this)
    }

    override fun include(target: MinecraftTarget) {
        includeTargets.add(target)
    }

    override abstract val api: DependencyCollector
    override abstract val compileOnlyApi: DependencyCollector
    override abstract val localRuntime: DependencyCollector
    override abstract val localImplementation: DependencyCollector
    override abstract val externalRuntime: DependencyCollector
    override abstract val externalCompile: DependencyCollector
    override abstract val externalApi: DependencyCollector

    override abstract val modApi: DependencyCollector
    override abstract val modCompileOnlyApi: DependencyCollector
    override abstract val modImplementation: DependencyCollector
    override abstract val modRuntimeOnly: DependencyCollector
    override abstract val modCompileOnly: DependencyCollector
    override abstract val modLocalRuntime: DependencyCollector
    override abstract val modLocalImplementation: DependencyCollector

    override val skipIncludeTransformation: SkipIncludeTransformationDependencyModifier = objectFactory.newInstance<SkipIncludeTransformationDependencyModifier>()
    override val extractIncludes: ExtractIncludesDependencyModifier = objectFactory.newInstance<ExtractIncludesDependencyModifier>()
    override val stripIncludes: StripIncludesDependencyModifier = objectFactory.newInstance<StripIncludesDependencyModifier>()

    override fun fabricApi(apiVersion: String) {
        modApi.add(minecraftVersion.map {
            fabricApiDependency(apiVersion, it)
        })
    }

    override fun fabricApi(apiVersion: Provider<String>) {
        addLazyFabricApi(apiVersion, minecraftVersion)
    }

    override fun fabricApi(apiVersion: String, minecraftVersion: String) {
        modApi.add(fabricApiDependency(apiVersion, minecraftVersion))
    }

    override fun fabricApi(apiVersion: Provider<String>, minecraftVersion: String) {
        modApi.add(apiVersion.map {
            fabricApiDependency(it, minecraftVersion)
        })
    }

    override fun fabricApi(apiVersion: String, minecraftVersion: Provider<String>) {
        modApi.add(minecraftVersion.orElse(this.minecraftVersion).map {
            fabricApiDependency(apiVersion, it)
        })
    }

    override fun fabricApi(apiVersion: Provider<String>, minecraftVersion: Provider<String>) {
        addLazyFabricApi(apiVersion, minecraftVersion.orElse(this.minecraftVersion))
    }

    private fun addLazyFabricApi(apiVersion: Provider<String>, minecraftVersion: Provider<String>) {
        modApi.add(
            apiVersion.zip(minecraftVersion, ::Pair)
                .map { (apiVersion, minecraftVersion) ->
                    fabricApiDependency(apiVersion, minecraftVersion)
                }
        )
    }

    private fun fabricApiDependency(apiVersion: String, minecraftVersion: String) =
        dependencyFactory.create("net.fabricmc.fabric-api", "fabric-api", "$apiVersion+$minecraftVersion")

    abstract class RemapSourceNamespaceDependencyModifier @Inject constructor(
        private val sourceNamespace: String,
        private val dependencyHandler: ClocheDependencyHandler,
    ) : DependencyModifier() {
        override fun modifyImplementation(dependency: ModuleDependency) {
            require(dependency is ExternalModuleDependency) {
                "remapFrom(\"$sourceNamespace\") only supports external module dependencies; got ${dependency::class.java.name}"
            }

            dependencyHandler.recordRemapSourceNamespace(sourceNamespace)

            dependency.attributes {
                attribute(REMAP_SOURCE_NAMESPACE_ATTRIBUTE, sourceNamespace)
            }
        }
    }

    abstract class SkipIncludeTransformationDependencyModifier : DependencyModifier() {
        override fun modifyImplementation(dependency: ModuleDependency) {
            dependency.attributes {
                attribute(IncludeTransformationStateAttribute.ATTRIBUTE, IncludeTransformationStateAttribute.None)
            }
        }
    }

    abstract class ExtractIncludesDependencyModifier : DependencyModifier() {
        override fun modifyImplementation(dependency: ModuleDependency) {
            dependency.attributes {
                attribute(IncludeTransformationStateAttribute.ATTRIBUTE, IncludeTransformationStateAttribute.Extracted)
            }
        }
    }

    abstract class StripIncludesDependencyModifier : DependencyModifier() {
        override fun modifyImplementation(dependency: ModuleDependency) {
            dependency.attributes {
                attribute(IncludeTransformationStateAttribute.ATTRIBUTE, IncludeTransformationStateAttribute.Stripped)
            }
        }
    }
}

internal abstract class ScopedDependencyHandler @Inject constructor(version: Provider<String>) :
    ClocheDependencyHandler(version), MainCompilationDependencies {
    override val remapClasspath: DependencyCollector get() = remapInputs
    internal lateinit var requestGame: (String, String, Boolean) -> FileCollection
    internal lateinit var addRemapClasspath: (FileCollection) -> Unit
    override fun forgeMinecraft(minecraftVersion: String, loaderVersion: String) = requestGame(minecraftVersion, loaderVersion, false)
    override fun neoforgeMinecraft(minecraftVersion: String, loaderVersion: String) = requestGame(minecraftVersion, loaderVersion, true)
    override fun remapClasspath(files: FileCollection) = addRemapClasspath(files)
}
