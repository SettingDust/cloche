package earth.terrarium.cloche.model

import com.google.auto.service.AutoService
import earth.terrarium.cloche.ClocheExtension
import earth.terrarium.cloche.api.target.targetName
import net.msrandom.minecraftcodev.core.utils.extension
import org.gradle.api.Project
import org.gradle.tooling.provider.model.ToolingModelBuilder

@AutoService(ToolingModelBuilder::class)
class TargetsModelBuilder : ToolingModelBuilder {
    override fun canBuild(modelName: String) =
        modelName == TargetsModel::class.qualifiedName

    override fun buildAll(modelName: String, project: Project): TargetsModel {
        val cloche = project.extension<ClocheExtension>()
        val commons = cloche.commonTargets.map { common ->
            // Includes transitive dependants in the order supplied by Cloche.
            val dependants = common.dependents.get()
            TargetsModelImpl.Common(
                common.name,
                common.sourceSet.name,
                common.dependsOn.map { it.name },
                dependants.map { it.name },
                dependants.map { it.loaderName },
                common.minecraftVersions.get().toList(),
            )
        }
        val targets = cloche.targets.map { target ->
            TargetsModelImpl.Platform(
                target.targetName,
                target.sourceSet.name,
                target.dependsOn.map { it.name },
                target.loaderName,
                target.minecraftVersion.get(),
            )
        }
        return TargetsModelImpl(TargetsModelImpl.Snapshot(commons, targets))
    }
}
