package com.apimocktle.exporter.yapi

import com.apimocktle.exporter.model.ExportContext
import com.apimocktle.exporter.model.ExportFormat
import com.apimocktle.exporter.model.ExportResult
import com.apimocktle.exporter.model.OutputConfig
import com.apimocktle.exporter.springmvc.SpringMvcClassExporter
import com.apimocktle.exporter.yapi.model.YapiApiDoc
import com.apimocktle.exporter.yapi.model.YapiCart
import com.apimocktle.exporter.yapi.model.YapiCartList
import com.apimocktle.exporter.yapi.model.YapiProjectInfo
import com.apimocktle.exporter.yapi.model.YapiResponse
import com.apimocktle.settings.Settings
import com.apimocktle.testFramework.ApiMocktleLightCodeInsightFixtureTestCase
import com.apimocktle.testFramework.TestConfigReader
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * Integration: real PSI endpoints from a Spring controller are grouped by the
 * exporter as 模块 → 类（@Api(tags) 显示名）→ 方法 and uploaded into the fake
 * nested-folder server.
 */
class YapiExporterNestedFoldersTest : ApiMocktleLightCodeInsightFixtureTestCase() {

    override fun setUp() {
        super.setUp()
        loadFile("spring/RequestMapping.java")
        loadFile("spring/GetMapping.java")
        loadFile("spring/PostMapping.java")
        loadFile("spring/RestController.java")
        loadFile("spring/RequestBody.java")
        loadFile("spring/PathVariable.java")
        loadFile("io/swagger/annotations/Api.java")
        loadFile("io/swagger/annotations/ApiOperation.java")
        loadFile("io/swagger/annotations/ApiParam.java")
        loadFile("api/swagger/ProductDTO.java")
        loadFile("api/swagger/ProductController.java")
    }

    override fun createConfigReader() = TestConfigReader.fromRules(
        project,
        "class.tag" to "@io.swagger.annotations.Api#tags"
    )

    private class FakeClient(
        initial: List<YapiCart> = listOf(YapiCart("default", "默认分类"))
    ) : YapiApiClient {
        val carts = initial.toMutableList()
        val apis = mutableListOf<Triple<String, String, String>>() // id, catId, "METHOD path"
        private var nextCart = 0
        private var nextApi = 0

        override suspend fun listProjects(): YapiResponse<List<YapiProjectInfo>> = YapiResponse.success(emptyList())
        override suspend fun listCarts(): YapiResponse<YapiCartList> = YapiResponse.success(YapiCartList(carts.toList(), true))
        override suspend fun createCart(name: String, desc: String, parentId: String?): YapiResponse<YapiCart> {
            val cart = YapiCart("cart-${nextCart++}", name, parentId)
            carts.add(cart)
            return YapiResponse.success(cart)
        }

        override suspend fun listApis(catId: String): YapiResponse<JsonArray> = YapiResponse.success(JsonArray())
        override suspend fun findExistingApi(catId: String, path: String, method: String): String? =
            apis.firstOrNull { it.second == catId && it.third.equals("${method.uppercase()} $path", ignoreCase = true) }?.first

        override suspend fun findExistingApiInfo(catId: String, path: String, method: String): ExistingApiInfo? = null
        override suspend fun findExistingApiData(catId: String, path: String, method: String): JsonObject? = null

        override suspend fun uploadApi(
            doc: YapiApiDoc,
            catId: String,
            updateConfirmation: UpdateConfirmation
        ): YapiResponse<Unit> {
            if (!updateConfirmation.confirm(doc, catId)) return YapiResponse.success(Unit)
            return uploadApi(doc, catId, findExistingApi(catId, doc.path, doc.method))
        }

        override suspend fun uploadApi(doc: YapiApiDoc, catId: String, existingId: String?): YapiResponse<Unit> {
            val key = "${doc.method.uppercase()} ${doc.path}"
            if (existingId != null) {
                val i = apis.indexOfFirst { it.first == existingId }
                if (i >= 0) {
                    apis[i] = Triple(existingId, catId, key)
                    return YapiResponse.success(Unit)
                }
            }
            apis.add(Triple("api-${nextApi++}", catId, key))
            return YapiResponse.success(Unit)
        }
    }

    fun testExporterGroupsEndpointsByModuleThenApiTagsName() = runTest {
        val psiClass = findClass("com.itangcent.swagger.ProductController")!!
        val endpoints = SpringMvcClassExporter(project).export(psiClass)
        assertTrue("fixture should produce endpoints", endpoints.isNotEmpty())

        val client = FakeClient()
        val provider = object : YapiApiClientProvider {
            override val serverUrl: String = "http://localhost:4000"
            override suspend fun init(): Boolean = true
            override suspend fun getClient(projectId: String): YapiApiClient = client
        }
        val exporter = YapiExporter(project, provider)
        val context = ExportContext(
            project = project,
            endpoints = endpoints,
            exportFormat = ExportFormat.YAPI,
            settings = Settings(),
            outputConfig = OutputConfig()
        )
        val result = exporter.exportToProject(context, client, "http://localhost:4000", "p1", false)

        assertTrue("expected success, got $result", result is ExportResult.Success)
        assertEquals(endpoints.size, (result as ExportResult.Success).count)
        // Module folder is package-derived (swagger); class folder uses @Api(tags).
        assertEquals(3, client.carts.size)
        assertEquals("swagger", client.carts[1].name)
        assertNull(client.carts[1].parentId)
        assertEquals("Product Management", client.carts[2].name)
        assertEquals("cart-0", client.carts[2].parentId)
        assertTrue("all endpoints under the class folder", client.apis.all { it.second == "cart-1" })
        assertEquals(endpoints.size, client.apis.size)

        // Second export updates in place without creating folders.
        val again = exporter.exportToProject(context, client, "http://localhost:4000", "p1", false)
        assertTrue("expected success, got $again", again is ExportResult.Success)
        assertEquals("no new folders on re-export", 3, client.carts.size)
        assertEquals("no duplicate APIs on re-export", endpoints.size, client.apis.size)
    }
}
