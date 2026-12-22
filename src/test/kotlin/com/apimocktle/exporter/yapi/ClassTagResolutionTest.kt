package com.apimocktle.exporter.yapi

import com.apimocktle.extension.ExtensionConfigRegistry
import com.apimocktle.psi.helper.ApiMetadataResolver
import com.apimocktle.psi.helper.UnifiedDocHelper
import com.apimocktle.rule.engine.RuleEngine
import com.apimocktle.testFramework.ApiMocktleLightCodeInsightFixtureTestCase
import com.apimocktle.testFramework.TestConfigReader
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil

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

    override fun createConfigReader(): TestConfigReader {
        // Use the real extension config files: the tag rules live there, and
        // regressions such as a broken Groovy rule only show up end-to-end.
        ExtensionConfigRegistry.loadExtensions()
        val content = listOf("swagger", "swagger3")
            .mapNotNull { ExtensionConfigRegistry.getExtension(it)?.content }
            .joinToString("\n")
        return TestConfigReader.fromConfigText(project, content)
    }

    private fun resolver() = ApiMetadataResolver(RuleEngine.getInstance(project), UnifiedDocHelper.getInstance(project))

    private fun controllerOf(file: PsiFile, name: String = "ProbeController"): PsiClass =
        PsiTreeUtil.findChildrenOfType(file, PsiClass::class.java).firstOrNull { it.name == name }
            ?: error("no class $name in ${file.name}")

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

    fun testSwagger2ApiValueNamesTheClass() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/ApiValueController.java", """
            package tagcases;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.RestController;
            @Api(value = "Legacy Value Tag")
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Legacy Value Tag", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger2ApiBareValueNamesTheClass() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/ApiBareController.java", """
            package tagcases;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.RestController;
            @Api("Bare Value Tag")
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Bare Value Tag", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger2TagsTakesPriorityOverValue() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/ApiBothController.java", """
            package tagcases;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.RestController;
            @Api(value = "some description", tags = "Tags Win")
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Tags Win", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger2EmptyTagsArrayFallsBackToValue() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/ApiEmptyTagsController.java", """
            package tagcases;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.RestController;
            @Api(tags = {}, value = "Legacy After Empty Array")
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Legacy After Empty Array", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger3TagsContainerUsesFirstTag() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/TagsContainerController.java", """
            package tagcases;
            import io.swagger.v3.oas.annotations.tags.Tag;
            import io.swagger.v3.oas.annotations.tags.Tags;
            import org.springframework.web.bind.annotation.RestController;
            @Tags({@Tag(name = "Container Tag"), @Tag(name = "Other")})
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Container Tag", resolver().resolveClassTag(psiClass))
    }

    fun testSwagger3SingleTagsContainerUsesTag() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/TagsSingleController.java", """
            package tagcases;
            import io.swagger.v3.oas.annotations.tags.Tag;
            import io.swagger.v3.oas.annotations.tags.Tags;
            import org.springframework.web.bind.annotation.RestController;
            @Tags(@Tag(name = "Single Container Tag"))
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Single Container Tag", resolver().resolveClassTag(psiClass))
    }

    fun testInheritedTagFromSuperClass() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/SubController.java", """
            package tagcases;
            import io.swagger.annotations.Api;
            import org.springframework.web.bind.annotation.RestController;
            @Api(tags = "Base Controller Tag")
            class BaseController {}
            @RestController
            public class ProbeController extends BaseController {}
        """.trimIndent()))
        assertEquals("Base Controller Tag", resolver().resolveClassTag(psiClass))
    }

    fun testInheritedTagFromApiInterface() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/InterfaceController.java", """
            package tagcases;
            import io.swagger.v3.oas.annotations.tags.Tag;
            import org.springframework.web.bind.annotation.RestController;
            @Tag(name = "Interface Tag")
            interface ProbeApi {}
            @RestController
            public class ProbeController implements ProbeApi {}
        """.trimIndent()))
        assertEquals("Interface Tag", resolver().resolveClassTag(psiClass))
    }

    fun testOwnTagOverridesInheritedTag() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/OwnTagController.java", """
            package tagcases;
            import io.swagger.v3.oas.annotations.tags.Tag;
            import org.springframework.web.bind.annotation.RestController;
            @Tag(name = "Base Tag")
            class BaseController {}
            @Tag(name = "Own Tag")
            @RestController
            public class ProbeController extends BaseController {}
        """.trimIndent()))
        assertEquals("Own Tag", resolver().resolveClassTag(psiClass))
    }

    fun testMetaAnnotationCarryingTag() = runTest {
        val psiClass = controllerOf(loadFile("tagcases/MetaTagController.java", """
            package tagcases;
            import io.swagger.v3.oas.annotations.tags.Tag;
            import org.springframework.web.bind.annotation.RestController;
            @Tag(name = "Meta Annotation Tag")
            @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE)
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface AdminApi {}
            @AdminApi
            @RestController
            public class ProbeController {}
        """.trimIndent()))
        assertEquals("Meta Annotation Tag", resolver().resolveClassTag(psiClass))
    }
}
