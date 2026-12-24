pluginManagement {
    includeBuild("../..")
    repositories {
        exclusiveContent {
            forRepository { maven("https://settingdust-maven.web.app/maven/") }
            filter {
                includeModuleByRegex("net[.]msrandom", "minecraft-codev-(core|forge|fabric|mixins|runs|access-widener|remapper|decompiler|includes)")
                includeModule("net.msrandom", "classpath-api-stubs")
            }
        }
        maven("https://maven.fabricmc.net/")
        maven("https://maven.neoforged.net/releases/")
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.msrandom.net/repository/cloche/")
    }
}

rootProject.name = "cloche-source-namespace-remap-integration"

include(
    "fixture-default",
    "fixture-srg",
    "fixture-child",
    "fixture-ordinary-compile",
    "fixture-ordinary-runtime",
    "fixture-policy-helper",
    "fixture-remap-root",
)