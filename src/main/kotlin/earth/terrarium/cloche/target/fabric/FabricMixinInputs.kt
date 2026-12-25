package earth.terrarium.cloche.target.fabric

import earth.terrarium.cloche.api.target.compilation.FabricIncludedClient
import org.gradle.api.file.FileCollection

// Separate client compilations already package their own resources.
internal fun FabricCompilationImpl.declareClientMixins(client: FabricClientSecondarySourceSets) {
    declareClientMixins(client.packagedMixins)
}

internal fun FabricCompilationImpl.declareClientMixins(client: FabricIncludedClient) {
    val configs = client.mixins
    packagedMixins.from(configs)
    declareClientMixins(configs)
}

private fun FabricCompilationImpl.declareClientMixins(configs: FileCollection) {
    generateMetadataTask.configure {
        clientMixinConfigs.from(configs)
    }
}
