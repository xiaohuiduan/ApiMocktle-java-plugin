package com.apimocktle.exporter.yapi

import com.apimocktle.exporter.yapi.model.YapiApiDoc
import com.apimocktle.exporter.yapi.model.YapiResponse
import com.apimocktle.i18n.ApiMocktleBundle

/**
 * Resolves the nested folder for one endpoint and uploads its document.
 *
 * When the interface is not yet in the target class folder, an old flat
 * category named after the class is searched for it; its record id is then
 * passed to `save`, which tells ApiMocktle to move the record into the new
 * class folder (keeping its id and manual edits). Confirmation modes see the
 * category that actually holds the record, so `NEVER_UPDATE` still skips it.
 */
object NestedYapiUploader {

    data class Outcome(val catId: String?, val response: YapiResponse<Unit>)

    suspend fun upload(
        client: YapiApiClient,
        resolver: YapiFolderResolver,
        target: ExportGrouping.Target,
        doc: YapiApiDoc,
        confirmation: UpdateConfirmation
    ): Outcome {
        val catId = resolver.resolveTarget(target)
            ?: return Outcome(
                null,
                YapiResponse.failure(ApiMocktleBundle.message("error.yapi.cartUnresolved", target.display))
            )
        var existingId = client.findExistingApi(catId, doc.path, doc.method)
        var existingCatId = catId
        if (existingId == null) {
            val legacyId = resolver.legacyCartId(target, catId)
            if (legacyId != null) {
                val migrated = client.findExistingApi(legacyId, doc.path, doc.method)
                if (migrated != null) {
                    existingId = migrated
                    existingCatId = legacyId
                }
            }
        }
        val response = if (existingId != null && existingCatId != catId) {
            if (confirmation.confirm(doc, existingCatId)) {
                client.uploadApi(doc, catId, existingId)
            } else {
                YapiResponse.success(Unit)
            }
        } else {
            client.uploadApi(doc, catId, confirmation)
        }
        return Outcome(catId, response)
    }
}
