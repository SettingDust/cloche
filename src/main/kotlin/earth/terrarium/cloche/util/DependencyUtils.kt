package earth.terrarium.cloche.util

import earth.terrarium.cloche.ClocheExtension
import earth.terrarium.cloche.api.target.ClocheTarget
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.artifacts.dsl.DependencyHandler
import org.gradle.api.attributes.Attribute
import org.gradle.api.plugins.jvm.JvmComponentDependencies

private val targetAttribute = Attribute.of("earth.terrarium.cloche.target", String::class.java)

/** Select the root project variant belonging to this Cloche target. */
@Suppress("UnstableApiUsage")
fun DependencyHandler.target(target: ClocheTarget): ProjectDependency = project(":").apply {
    target.capabilitySuffix?.let { suffix -> capabilities { requireFeature(suffix) } }
    attributes { attribute(targetAttribute, target.name) }
}

fun DependencyHandler.target(name: String): ProjectDependency =
    target(extensions.getByType(ClocheExtension::class.java).targets.getByName(name))

fun JvmComponentDependencies.target(target: ClocheTarget): ProjectDependency = project.dependencies.target(target)

fun JvmComponentDependencies.target(name: String): ProjectDependency = project.dependencies.target(name)
