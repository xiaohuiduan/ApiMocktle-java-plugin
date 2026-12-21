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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure grouping rules: module → class (annotation display name) → method.
 */
class ExportGroupingTest {

    @Test
    fun `package module strips the shared prefix and boilerplate segments`() {
        val packages = listOf(
            "cn.iocoder.yudao.module.pay.controller.admin.order",
            "cn.iocoder.yudao.module.pay.controller.admin.refund",
            "cn.iocoder.yudao.module.user.controller"
        )
        val shared = ExportGrouping.sharedPackagePrefix(packages)
        assertEquals(listOf("cn", "iocoder", "yudao", "module"), shared)
        assertEquals("pay", ExportGrouping.packageModule(packages[0], shared))
        assertEquals("user", ExportGrouping.packageModule(packages[2], shared))
    }

    @Test
    fun `single package project uses its most specific non boilerplate segment`() {
        val shared = ExportGrouping.sharedPackagePrefix(listOf("cn.acme.pay.controller"))
        assertEquals(listOf("cn", "acme", "pay", "controller"), shared)
        assertEquals("pay", ExportGrouping.packageModule("cn.acme.pay.controller", shared))
    }

    @Test
    fun `multi module projects use project modules and single module uses package module`() {
        assertTrue(ExportGrouping.isMultiModule(listOf("finance-owner-wallet-log", "finance-wallet-log", "")))
        assertFalse(ExportGrouping.isMultiModule(listOf("root-app", "", "root-app")))
        assertFalse(ExportGrouping.isMultiModule(listOf("", "  ")))

        assertEquals(
            "finance-owner-wallet-log",
            ExportGrouping.moduleName("finance-owner-wallet-log", "wallet", multiModule = true)
        )
        assertEquals(
            "wallet",
            ExportGrouping.moduleName("finance-owner-wallet-log", "wallet", multiModule = false)
        )
        // Each falls back to the other when the preferred label is empty.
        assertEquals("wallet", ExportGrouping.moduleName("", "wallet", multiModule = true))
        assertEquals("root-app", ExportGrouping.moduleName("root-app", "", multiModule = false))
    }

    @Test
    fun `class label prefers the annotation display name and falls back to the class name`() {
        assertEquals("微信支付回调V2", ExportGrouping.classLabel("微信支付回调V2", "com.acme.pay.PayCallbackController"))
        assertEquals("PayCallbackController", ExportGrouping.classLabel(null, "com.acme.pay.PayCallbackController"))
        assertEquals("PayCallbackController", ExportGrouping.classLabel("  ", "com.acme.pay.PayCallbackController"))
        assertEquals("anonymous", ExportGrouping.classLabel(null, null))
    }

    @Test
    fun `target combines module and class coordinates`() {
        val target = ExportGrouping.target(
            projectModule = "yudao-module-pay",
            packageModule = "pay",
            multiModule = true,
            displayName = "微信支付回调V2",
            qualifiedClassName = "cn.iocoder.yudao.module.pay.controller.PayCallbackController"
        )
        assertEquals("yudao-module-pay", target.module)
        assertEquals("微信支付回调V2", target.classLabel)
        assertEquals("PayCallbackController", target.legacyClass)
        assertEquals("yudao-module-pay/微信支付回调V2", target.display)

        val noModule = ExportGrouping.target("", "", false, "支付", "com.acme.PayController")
        assertEquals("支付", noModule.display)
    }
}

/**
 * Folder resolution against an in-memory fake server.
 */
class YapiFolderResolverTest {

    private class FakeClient(
        initial: List<YapiCart>,
        private val hierarchical: Boolean
    ) : YapiApiClient {
        val carts = initial.toMutableList()
        val created = mutableListOf<Pair<String, String?>>()
        private var next = 0

        override suspend fun listProjects(): YapiResponse<List<YapiProjectInfo>> = YapiResponse.success(emptyList())

        override suspend fun listCarts(): YapiResponse<YapiCartList> =
            YapiResponse.success(YapiCartList(carts.toList(), hierarchical))

        override suspend fun createCart(name: String, desc: String, parentId: String?): YapiResponse<YapiCart> {
            val cart = YapiCart("new-${next++}", name, parentId)
            carts.add(cart)
            created.add(name to parentId)
            return YapiResponse.success(cart)
        }

        override suspend fun listApis(catId: String): YapiResponse<JsonArray> = YapiResponse.success(JsonArray())
        override suspend fun findExistingApi(catId: String, path: String, method: String): String? = null
        override suspend fun findExistingApiInfo(catId: String, path: String, method: String): ExistingApiInfo? = null
        override suspend fun findExistingApiData(catId: String, path: String, method: String): JsonObject? = null
        override suspend fun uploadApi(doc: YapiApiDoc, catId: String, updateConfirmation: UpdateConfirmation): YapiResponse<Unit> =
            YapiResponse.success(Unit)

        override suspend fun uploadApi(doc: YapiApiDoc, catId: String, existingId: String?): YapiResponse<Unit> =
            YapiResponse.success(Unit)
    }

    @Test
    fun `nested target creates module then class folder and reuses them`() = runBlocking {
        val client = FakeClient(listOf(YapiCart("default", "默认分类")), hierarchical = true)
        val resolver = YapiFolderResolver(client, client.carts.toList(), true)
        val target = ExportGrouping.Target("yudao-module-pay", "微信支付回调V2", "PayCallbackController")

        val first = resolver.resolveTarget(target)
        assertEquals("new-1", first)
        assertEquals(listOf("yudao-module-pay" to null, "微信支付回调V2" to "new-0"), client.created)

        val second = resolver.resolveTarget(target)
        assertEquals("new-1", second)
        assertEquals("second resolve reuses the folders", 2, client.created.size)
    }

    @Test
    fun `same class label under two modules gets two folders`() = runBlocking {
        val client = FakeClient(
            listOf(
                YapiCart("default", "默认分类"),
                YapiCart("m-a", "模块A"),
                YapiCart("c-a", "支付", "m-a"),
                YapiCart("m-b", "模块B"),
                YapiCart("c-b", "支付", "m-b")
            ),
            hierarchical = true
        )
        val resolver = YapiFolderResolver(client, client.carts.toList(), true)

        assertEquals("c-a", resolver.resolveTarget(ExportGrouping.Target("模块A", "支付", "PayController")))
        assertEquals("c-b", resolver.resolveTarget(ExportGrouping.Target("模块B", "支付", "PayController")))
        assertTrue("both folders exist already, nothing created", client.created.isEmpty())
    }

    @Test
    fun `plain YApi server keeps the old flat class name category`() = runBlocking {
        val client = FakeClient(listOf(YapiCart("old", "PayCallbackController")), hierarchical = false)
        val resolver = YapiFolderResolver(client, client.carts.toList(), false)

        val id = resolver.resolveTarget(ExportGrouping.Target("pay", "微信支付回调V2", "PayCallbackController"))
        assertEquals("old", id)
        assertTrue(client.created.isEmpty())
        assertNull(resolver.legacyCartId(ExportGrouping.Target("pay", "微信支付回调V2", "PayCallbackController"), "old"))
    }

    @Test
    fun `legacy flat category is found for migration but managed module folders are not`() = runBlocking {
        val client = FakeClient(
            listOf(
                YapiCart("default", "默认分类"),
                YapiCart("m-a", "模块A"),
                YapiCart("c-a", "支付", "m-a"),
                YapiCart("legacy", "PayCallbackController")
            ),
            hierarchical = true
        )
        val resolver = YapiFolderResolver(client, client.carts.toList(), true)
        val target = ExportGrouping.Target("模块A", "支付", "PayCallbackController")
        val catId = resolver.resolveTarget(target)
        assertEquals("c-a", catId)
        assertEquals("legacy", resolver.legacyCartId(target, catId!!))

        // A root folder that is actually a managed module folder (same name as the
        // class) must not be treated as the legacy category.
        val moduleNamedLikeClass = ExportGrouping.Target("PayCallbackController", "支付", "PayCallbackController")
        val moduleFolder = FakeClient(listOf(YapiCart("mod", "PayCallbackController")), hierarchical = true)
        val moduleResolver = YapiFolderResolver(moduleFolder, moduleFolder.carts.toList(), true)
        val moduleCat = moduleResolver.resolveTarget(moduleNamedLikeClass)
        assertEquals("new-0", moduleCat)
        assertEquals(listOf("支付" to "mod"), moduleFolder.created)
        assertNull(moduleResolver.legacyCartId(moduleNamedLikeClass, moduleCat!!))
    }
}
