package earth.terrarium.cloche.target.compilation

import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.attributes.Category
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.named
import java.io.File

/** Reselect on the resolved graph: no second dependency declaration or guessed classifiers. */
internal fun Project.dependencyInjectionData(configuration: Provider<out Configuration>): Provider<List<File>> {
    val category = objects.named<Category>("interfaceinjection")
    val variants = configuration.flatMap { cfg ->
        cfg.incoming.artifactView {
            withVariantReselection()
            componentFilter { it is ModuleComponentIdentifier }
            attributes.attribute(Category.CATEGORY_ATTRIBUTE, category)
        }.artifacts.resolvedArtifacts
    }
    val originals = getRawNonProjectArtifacts(configuration).flatMap { it.artifacts.resolvedArtifacts }
    return variants.zip(originals) { selected, artifacts ->
        // A component lacking the category attribute can still match a Gradle request.
        val data = selected.filter {
            it.variant.attributes.getAttribute(Category.CATEGORY_ATTRIBUTE)?.name == "interfaceinjection"
        }
        val provided = data.mapTo(hashSetOf()) { it.id.componentIdentifier }
        buildList {
            for (artifact in data) {
                require(artifact.file.extension.equals("json", ignoreCase = true)) {
                    "Expected interface injection JSON for ${artifact.id.componentIdentifier}: ${artifact.file}"
                }
                add(artifact.file)
            }
            for (artifact in artifacts) {
                if (artifact.id.componentIdentifier !in provided && artifact.file.extension.equals("jar", ignoreCase = true)) {
                    add(artifact.file)
                }
            }
        }
    }
}
