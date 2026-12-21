package com.apimocktle.exporter.yapi

import com.apimocktle.exporter.yapi.model.YapiApiDoc
import com.apimocktle.exporter.yapi.model.YapiCart
import com.apimocktle.exporter.yapi.model.YapiCartList
import com.apimocktle.exporter.yapi.model.YapiProjectInfo
import com.apimocktle.exporter.yapi.model.YapiResponse
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end (in memory) checks of the nested export: folder creation,
 * in-place updates, legacy-category migration and the plain-YApi fallback.
 */
class NestedYapiUploaderTest {

    private data class StoredApi(
        var id: String,
        var catId: String,
        var path: String,
        var method: String,
        var title: String
    )

    /** Fake ApiMocktle server with the nested-folder extension semantics. */
    private class FakeServer(
        initial: List<YapiCart> = listOf(YapiCart("default", "默认分类")),
        private val hierarchical: Boolean = true
    ) : YapiApiClient {
        val carts = initial.toMutableList()
        val apis = mutableListOf<StoredApi>()
        private var nextCart = 0
        private var nextApi = 0

        override suspend fun listProjects(): YapiResponse<List<YapiProjectInfo>> = YapiResponse.success(emptyList())
        override suspend fun listCarts(): YapiResponse<YapiCartList> =
            YapiResponse.success(YapiCartList(carts.toList(), hierarchical))

        override suspend fun createCart(name: String, desc: String, parentId: String?): YapiResponse<YapiCart> {
            val cart = YapiCart("cart-${nextCart++}", name, parentId)
            carts.add(cart)
            return YapiResponse.success(cart)
        }

        override suspend fun listApis(catId: String): YapiResponse<JsonArray> = YapiResponse.success(JsonArray())

        override suspend fun findExistingApi(catId: String, path: String, method: String): String? =
            find(catId, path, method)?.id

        override suspend fun findExistingApiInfo(catId: String, path: String, method: String): ExistingApiInfo? =
            find(catId, path, method)?.let { ExistingApiInfo(it.id, it.title) }

        override suspend fun findExistingApiData(catId: String, path: String, method: String): JsonObject? = null

        private fun find(catId: String, path: String, method: String): StoredApi? =
            apis.firstOrNull { it.catId == catId && it.path == path && it.method.equals(method, ignoreCase = true) }

        override suspend fun uploadApi(
            doc: YapiApiDoc,
            catId: String,
            updateConfirmation: UpdateConfirmation
        ): YapiResponse<Unit> {
            if (!updateConfirmation.confirm(doc, catId)) return YapiResponse.success(Unit)
            return uploadApi(doc, catId, findExistingApi(catId, doc.path, doc.method))
        }

        override suspend fun uploadApi(doc: YapiApiDoc, catId: String, existingId: String?): YapiResponse<Unit> {
            if (existingId != null) {
                val record = apis.firstOrNull { it.id == existingId }
                if (record != null) {
                    // ApiMocktle moves a record when save carries its explicit id.
                    record.catId = catId
                    record.title = doc.title
                    return YapiResponse.success(Unit)
                }
            }
            apis.add(StoredApi("api-${nextApi++}", catId, doc.path, doc.method, doc.title))
            return YapiResponse.success(Unit)
        }

        fun addLegacyApi(catId: String, path: String, method: String, title: String): StoredApi {
            val api = StoredApi("api-${nextApi++}", catId, path, method, title)
            apis.add(api)
            return api
        }
    }

    private class RecordingConfirmation(private val allow: Boolean = true) : UpdateConfirmation {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun confirm(doc: YapiApiDoc, catId: String): Boolean {
            calls.add(doc.path to catId)
            return allow
        }
    }

    private fun doc(path: String = "/pay", method: String = "GET") = YapiApiDoc(title = "支付", path = path, method = method)

    private fun target(
        module: String = "pay",
        cls: String = "微信支付回调V2",
        legacy: String = "PayCallbackController"
    ) = ExportGrouping.Target(module, cls, legacy)

    @Test
    fun `fresh export creates module then class folder and stores the api under the class folder`() = runBlocking {
        val server = FakeServer()
        val resolver = YapiFolderResolver(server, server.carts.toList(), true)
        val outcome = NestedYapiUploader.upload(server, resolver, target(), doc(), RecordingConfirmation())

        assertTrue(outcome.response.isSuccess)
        assertEquals(
            listOf("pay" to null, "微信支付回调V2" to "cart-0"),
            server.carts.drop(1).map { it.name to it.parentId }
        )
        assertEquals("cart-1", outcome.catId)
        assertEquals(1, server.apis.size)
        assertEquals("cart-1", server.apis[0].catId)
        assertEquals("api-0", server.apis[0].id)
    }

    @Test
    fun `api in the old flat category is moved into the new class folder keeping its id`() = runBlocking {
        val server = FakeServer(listOf(YapiCart("default", "默认分类"), YapiCart("legacy", "PayCallbackController")))
        val legacy = server.addLegacyApi("legacy", "/pay", "GET", "支付")
        val resolver = YapiFolderResolver(server, server.carts.toList(), true)
        val confirmation = RecordingConfirmation()

        val outcome = NestedYapiUploader.upload(server, resolver, target(), doc(), confirmation)

        assertTrue(outcome.response.isSuccess)
        assertEquals("cart-1", outcome.catId)
        assertEquals(1, server.apis.size)
        assertEquals(legacy.id, server.apis[0].id)
        assertEquals("cart-1", server.apis[0].catId)
        assertEquals(listOf("/pay" to "legacy"), confirmation.calls)
    }

    @Test
    fun `never-update confirmation is asked about the legacy category and skips the move`() = runBlocking {
        val server = FakeServer(listOf(YapiCart("default", "默认分类"), YapiCart("legacy", "PayCallbackController")))
        val legacy = server.addLegacyApi("legacy", "/pay", "GET", "支付")
        val resolver = YapiFolderResolver(server, server.carts.toList(), true)
        val confirmation = RecordingConfirmation(allow = false)

        val outcome = NestedYapiUploader.upload(server, resolver, target(), doc(), confirmation)

        assertTrue(outcome.response.isSuccess)
        assertEquals(listOf("/pay" to "legacy"), confirmation.calls)
        assertEquals("legacy", server.apis[0].catId)
        assertEquals(legacy.id, server.apis[0].id)
    }

    @Test
    fun `second upload reuses folders and updates the record in place`() = runBlocking {
        val server = FakeServer()
        val resolver = YapiFolderResolver(server, server.carts.toList(), true)
        val first = NestedYapiUploader.upload(server, resolver, target(), doc(), RecordingConfirmation())
        val firstCount = server.carts.size
        val second = NestedYapiUploader.upload(server, resolver, target(), doc(), RecordingConfirmation())

        assertEquals(first.catId, second.catId)
        assertEquals("no new folders on re-export", firstCount, server.carts.size)
        assertEquals("record updated in place, not duplicated", 1, server.apis.size)
        assertEquals("api-0", server.apis[0].id)
    }

    @Test
    fun `plain YApi server stores under the old flat class name folder`() = runBlocking {
        val server = FakeServer(listOf(YapiCart("old", "PayCallbackController")), hierarchical = false)
        val resolver = YapiFolderResolver(server, server.carts.toList(), false)
        val outcome = NestedYapiUploader.upload(server, resolver, target(), doc(), RecordingConfirmation())

        assertTrue(outcome.response.isSuccess)
        assertEquals("old", outcome.catId)
        assertEquals(1, server.carts.size)
        assertEquals("old", server.apis[0].catId)
    }
}
