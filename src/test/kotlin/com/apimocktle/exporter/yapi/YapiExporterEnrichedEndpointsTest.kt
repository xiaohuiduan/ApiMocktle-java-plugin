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
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil

/**
 * Enriched PSI endpoints → nested export: module folders come from package
 * modules (no Maven model in the light fixture) and class folders from
 * `@Api(tags)` / `@Tag(name)`, including re-export idempotency.
 */
class YapiExporterEnrichedEndpointsTest : ApiMocktleLightCodeInsightFixtureTestCase() {

    private lateinit var productController: PsiClass
    private lateinit var payCallbackController: PsiClass
    private lateinit var orderController: PsiClass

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
        productController = classOf(loadFile("api/swagger/ProductController.java"))
        payCallbackController = classOf(loadFile("api/swagger/PayCallbackController.java"))
        loadFile("io/swagger/v3/oas/annotations/Operation.java")
        loadFile("io/swagger/v3/oas/annotations/Parameter.java")
        loadFile("io/swagger/v3/oas/annotations/Hidden.java")
        loadFile("io/swagger/v3/oas/annotations/tags/Tag.java")
        loadFile("io/swagger/v3/oas/annotations/tags/Tags.java")
        loadFile("io/swagger/v3/oas/annotations/media/Schema.java")
        loadFile("api/swagger3/OrderDTO.java")
        orderController = classOf(loadFile("api/swagger3/OrderController.java"))
    }

    private fun classOf(file: PsiFile): PsiClass =
        PsiTreeUtil.getChildOfType(file, PsiClass::class.java) ?: error("no class in ${file.name}")

    override fun createConfigReader() = TestConfigReader.fromRules(
        project,
        "class.tag" to "@io.swagger.annotations.Api#tags",
        "class.tag" to "@io.swagger.v3.oas.annotations.tags.Tag#name"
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

    fun testEnrichedEndpointsExportIntoModuleThenClassFolders() = runTest {
        val exporter = SpringMvcClassExporter(project)
        val extracted = listOf(productController, payCallbackController, orderController).flatMap { exporter.export(it) }
        assertTrue("fixture should produce endpoints", extracted.isNotEmpty())
        val endpoints = EndpointGroupingEnricher.enrich(project, extracted)
        // Enrichment happened before the exporter runs.
        val product = endpoints.filter { it.className == "com.itangcent.swagger.ProductController" }
        assertTrue(product.isNotEmpty() && product.all { it.classTag == "Product Management" })
        val order = endpoints.filter { it.className == "com.itangcent.swagger3.OrderController" }
        assertTrue(order.isNotEmpty() && order.all { it.classTag == "Order Management" })
        val pay = endpoints.filter { it.className == "com.itangcent.swagger.PayCallbackController" }
        assertTrue(pay.isNotEmpty() && pay.all { it.classTag == "微信支付回调V2" })

        val client = FakeClient()
        val provider = object : YapiApiClientProvider {
            override val serverUrl: String = "http://localhost:4000"
            override suspend fun init(): Boolean = true
            override suspend fun getClient(projectId: String): YapiApiClient = client
        }
        val yapiExporter = YapiExporter(project, provider)
        val context = ExportContext(
            project = project,
            endpoints = endpoints,
            exportFormat = ExportFormat.YAPI,
            settings = Settings(),
            outputConfig = OutputConfig()
        )
        val result = yapiExporter.exportToProject(context, client, "http://localhost:4000", "p1", false)
        assertTrue("expected success, got $result", result is ExportResult.Success)
        assertEquals(endpoints.size, (result as ExportResult.Success).count)

        val moduleNames = client.carts.filter { it.parentId == null }.map { it.name }
        assertTrue("swagger module folder expected in $moduleNames", moduleNames.contains("swagger"))
        assertTrue("swagger3 module folder expected in $moduleNames", moduleNames.contains("swagger3"))

        val byId = client.carts.associateBy { it.id }
        val classLabels = setOf("Product Management", "Order Management", "微信支付回调V2")
        for ((_, catId, key) in client.apis) {
            val cart = byId[catId] ?: error("api $key points at unknown cart $catId")
            assertTrue("api $key should live in a class folder, got ${cart.name}", cart.name in classLabels)
            val parent = byId[cart.parentId] ?: error("class folder ${cart.name} should have a module parent")
            assertTrue("${cart.name}'s parent should be a module folder, got ${parent.name}", parent.name == "swagger" || parent.name == "swagger3")
        }
        assertTrue("class folders must not be named after controller classes", client.carts.none { it.name == "ProductController" || it.name == "OrderController" || it.name == "PayCallbackController" })

        val cartsAfterFirst = client.carts.size
        val apisAfterFirst = client.apis.size
        val again = yapiExporter.exportToProject(context, client, "http://localhost:4000", "p1", false)
        assertTrue("expected success on re-export, got $again", again is ExportResult.Success)
        assertEquals("no new folders on re-export", cartsAfterFirst, client.carts.size)
        assertEquals("no duplicate APIs on re-export", apisAfterFirst, client.apis.size)
    }
}
