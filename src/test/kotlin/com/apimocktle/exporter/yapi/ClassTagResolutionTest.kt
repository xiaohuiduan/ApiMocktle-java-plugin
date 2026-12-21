package com.apimocktle.exporter.yapi

import com.apimocktle.psi.helper.ApiMetadataResolver
import com.apimocktle.psi.helper.UnifiedDocHelper
import com.apimocktle.rule.engine.RuleEngine
import com.apimocktle.testFramework.ApiMocktleLightCodeInsightFixtureTestCase
import com.apimocktle.testFramework.TestConfigReader

/**
 * The class-level display name feeding the export class folder:
 * `@Api(tags = "…")` (Swagger 2) → `@Tag(name = "…")` (Swagger 3) → class name.
 */
class ClassTagResolutionTest : ApiMocktleLightCodeInsightFixtureTestCase() {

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
        loadFile("api/swagger/PayCallbackController.java")
        loadFile("io/swagger/v3/oas/annotations/Operation.java")
        loadFile("io/swagger/v3/oas/annotations/Parameter.java")
        loadFile("io/swagger/v3/oas/annotations/Hidden.java")
        loadFile("io/swagger/v3/oas/annotations/tags/Tag.java")
        loadFile("io/swagger/v3/oas/annotations/tags/Tags.java")
        loadFile("io/swagger/v3/oas/annotations/media/Schema.java")
        loadFile("api/swagger3/OrderDTO.java")
        loadFile("api/swagger3/OrderController.java")
    }

    override fun createConfigReader() = TestConfigReader.fromRules(
        project,
        "class.tag" to "@io.swagger.annotations.Api#tags",
        "class.tag" to "@io.swagger.v3.oas.annotations.tags.Tag#name"
    )

    private fun resolver() = ApiMetadataResolver(RuleEngine.getInstance(project), UnifiedDocHelper.getInstance(project))

    fun testSwagger2ApiTagsNamesTheClass() = runTest {
        val psiClass = findClass("com.itangcent.swagger.ProductController")!!
        assertEquals("Product Management", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger3TagNameNamesTheClass() = runTest {
        val psiClass = findClass("com.itangcent.swagger3.OrderController")!!
        assertEquals("Order Management", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger2ApiTagsArrayUsesTheFirstTag() = runTest {
        val psiClass = findClass("com.itangcent.swagger.PayCallbackController")!!
        assertEquals("微信支付回调V2", resolver().resolveClassTag(psiClass))
    }

    fun testClassWithoutTagReturnsNullSoTheCallerFallsBackToTheClassName() = runTest {
        val psiClass = findClass("com.itangcent.swagger.ProductDTO")!!
        assertNull(resolver().resolveClassTag(psiClass))
        assertEquals("ProductDTO", ExportGrouping.classLabel(null, psiClass.qualifiedName))
    }
}
