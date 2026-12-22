package com.apimocktle.exporter.yapi

import com.apimocktle.dashboard.DashboardGrouping
import com.apimocktle.exporter.springmvc.SpringMvcClassExporter
import com.apimocktle.psi.helper.ApiMetadataResolver
import com.apimocktle.psi.helper.UnifiedDocHelper
import com.apimocktle.rule.engine.RuleEngine
import com.apimocktle.testFramework.ApiMocktleLightCodeInsightFixtureTestCase
import com.apimocktle.testFramework.TestConfigReader
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil

/**
 * PSI endpoints → grouped projection (the same enrichment the scanner runs
 * after extracting endpoints, and the same rules the dashboard tree uses).
 */
class EndpointGroupingEnricherTest : ApiMocktleLightCodeInsightFixtureTestCase() {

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

    private fun classOf(file: PsiFile, name: String? = null): PsiClass =
        PsiTreeUtil.findChildrenOfType(file, PsiClass::class.java)
            .firstOrNull { name == null || it.name == name }
            ?: error("no class ${name ?: ""} in ${file.name}")

    override fun createConfigReader() = TestConfigReader.fromRules(
        project,
        "class.tag" to "@io.swagger.annotations.Api#tags",
        "class.tag" to "@io.swagger.annotations.Api#value",
        "class.tag" to "@io.swagger.v3.oas.annotations.tags.Tag#name"
    )

    fun testEnricherFillsClassTagAndDashboardGroupsModuleThenClass() = runTest {
        val exporter = SpringMvcClassExporter(project)
        val extracted = listOf(productController, payCallbackController, orderController).flatMap { exporter.export(it) }
        assertTrue("fixture should produce endpoints", extracted.isNotEmpty())

        val interfaceController = classOf(loadFile("com/itangcent/probe/OrderApiImpl.java", """
            package com.itangcent.probe;
            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RestController;
            import io.swagger.v3.oas.annotations.tags.Tag;
            @Tag(name = "订单接口")
            interface OrderApi {}
            @RestController
            public class OrderApiImpl implements OrderApi {
                @GetMapping("/iface/list")
                public String list() { return "[]"; }
            }
        """.trimIndent()), "OrderApiImpl")
        val valueTagController = classOf(loadFile("com/itangcent/probe/ApiValueController.java", """
            package com.itangcent.probe;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.RestController;
            @Api(value = "旧版标签")
            @RestController
            public class ApiValueController {
                @GetMapping("/legacy/list")
                public String list() { return "[]"; }
            }
        """.trimIndent()))
        val dynamic = listOf(interfaceController, valueTagController).flatMap { exporter.export(it) }
        assertTrue("dynamic controllers should produce endpoints: ${dynamic.size}", dynamic.isNotEmpty())

        val endpoints = EndpointGroupingEnricher.enrich(project, extracted + dynamic)
        val product = endpoints.filter { it.className == "com.itangcent.swagger.ProductController" }
        assertTrue("ProductController endpoints should exist", product.isNotEmpty())
        assertTrue("classTag should come from @Api(tags): ${product.map { it.classTag }}", product.all { it.classTag == "Product Management" })

        val order = endpoints.filter { it.className == "com.itangcent.swagger3.OrderController" }
        assertTrue("OrderController endpoints should exist", order.isNotEmpty())
        assertTrue("classTag should come from @Tag(name): ${order.map { it.classTag }}", order.all { it.classTag == "Order Management" })

        val pay = endpoints.filter { it.className == "com.itangcent.swagger.PayCallbackController" }
        assertTrue("PayCallbackController endpoints should exist", pay.isNotEmpty())
        assertTrue("array tags should use the first tag: ${pay.map { it.classTag }}", pay.all { it.classTag == "微信支付回调V2" })

        val groups = DashboardGrouping.group(endpoints)
        val moduleNames = groups.map { it.module }
        assertTrue("package-derived module swagger expected in $moduleNames", moduleNames.contains("swagger"))
        assertTrue("package-derived module swagger3 expected in $moduleNames", moduleNames.contains("swagger3"))

        val classLabels = groups.flatMap { it.classes }.map { it.label }
        assertTrue("Product Management class node expected in $classLabels", classLabels.contains("Product Management"))
        assertTrue("Order Management class node expected in $classLabels", classLabels.contains("Order Management"))
        assertTrue("微信支付回调V2 class node expected in $classLabels", classLabels.contains("微信支付回调V2"))
        assertTrue("interface @Tag should name the class node: $classLabels", classLabels.contains("订单接口"))
        assertTrue("@Api(value) should name the class node: $classLabels", classLabels.contains("旧版标签"))
        assertFalse("tagged controller must not fall back to its class name", classLabels.contains("ProductController"))

        // The resolver itself still yields the same display names (sanity check for the rule config).
        val resolver = ApiMetadataResolver(RuleEngine.getInstance(project), UnifiedDocHelper.getInstance(project))
        assertEquals("Product Management", resolver.resolveClassTag(productController))
    }
}
