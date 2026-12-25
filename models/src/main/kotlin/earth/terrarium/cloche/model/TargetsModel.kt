package earth.terrarium.cloche.model

import java.io.Serializable

sealed interface Target : Serializable {
    val name: String?
    val sourceSetName: String
    val dependencies: List<CommonTarget>
}

data class CommonTarget(
    override val name: String,
    override val sourceSetName: String,
    override val dependencies: List<CommonTarget>,
    val dependants: List<MinecraftTarget>,
    val loaders: List<String>,
    val minecraftVersions: List<String>,
) : Target {
    // Back edges are derived from platform dependencies. Never traverse them recursively.
    private val dependantNames get() = dependants.map { it.sourceSetName }

    override fun equals(other: Any?): Boolean = this === other || other is CommonTarget &&
        name == other.name && sourceSetName == other.sourceSetName && dependencies == other.dependencies &&
        loaders == other.loaders && minecraftVersions == other.minecraftVersions && dependantNames == other.dependantNames

    override fun hashCode(): Int = sourceSetName.hashCode()

    override fun toString() = "CommonTarget(name=$name, sourceSetName=$sourceSetName, dependants=$dependantNames)"
}

data class MinecraftTarget(
    override val name: String?,
    override val sourceSetName: String,
    override val dependencies: List<CommonTarget>,
    val loader: String,
    val minecraftVersion: String,
) : Target

interface TargetsModel {
    val commons: List<CommonTarget>
    val targets: List<MinecraftTarget>
}

class TargetsModelImpl(private val snapshot: Snapshot) : TargetsModel, Serializable {
    // Gradle names are unique within each container. The unnamed platform uses the empty ID.
    class Snapshot(val commons: List<Common>, val targets: List<Platform>) : Serializable

    class Common(
        val name: String,
        val sourceSetName: String,
        val dependencyIds: List<String>,
        val dependantIds: List<String>,
        val loaders: List<String>,
        val minecraftVersions: List<String>,
    ) : Serializable

    class Platform(
        val name: String?,
        val sourceSetName: String,
        val dependencyIds: List<String>,
        val loader: String,
        val minecraftVersion: String,
    ) : Serializable

    constructor(commons: List<CommonTarget>, targets: List<MinecraftTarget>) : this(
        Snapshot(
            commons.map { common ->
                Common(
                    common.name, common.sourceSetName, common.dependencies.map { it.name },
                    common.dependants.map { it.name.orEmpty() }, common.loaders, common.minecraftVersions,
                )
            },
            targets.map { target ->
                Platform(
                    target.name, target.sourceSetName, target.dependencies.map { it.name },
                    target.loader, target.minecraftVersion,
                )
            },
        ),
    ) {
        cached = Graph(commons, targets)
    }

    // Both tooling getters must expose the same nodes, even when called in reverse order.
    @Transient
    private var cached: Graph? = null

    override val commons: List<CommonTarget> get() = graph().commons
    override val targets: List<MinecraftTarget> get() = graph().targets

    @Synchronized
    private fun graph(): Graph = cached ?: snapshot.link().also { cached = it }

    private class Graph(val commons: List<CommonTarget>, val targets: List<MinecraftTarget>)

    private fun Snapshot.link(): Graph {
        val dependencies = commons.associate { it.name to mutableListOf<CommonTarget>() }
        val dependants = commons.associate { it.name to mutableListOf<MinecraftTarget>() }
        val byName = commons.associate { common ->
            common.name to CommonTarget(
                common.name, common.sourceSetName, dependencies.getValue(common.name),
                dependants.getValue(common.name), common.loaders, common.minecraftVersions,
            )
        }
        val byId = targets.associate { target ->
            target.name.orEmpty() to MinecraftTarget(
                target.name, target.sourceSetName, target.dependencyIds.map(byName::getValue),
                target.loader, target.minecraftVersion,
            )
        }
        for (common in commons) {
            common.dependencyIds.mapTo(dependencies.getValue(common.name), byName::getValue)
            common.dependantIds.mapTo(dependants.getValue(common.name), byId::getValue)
        }
        return Graph(byName.values.toList(), byId.values.toList())
    }
}
