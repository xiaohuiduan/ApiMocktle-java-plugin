package com.apimocktle.dashboard

import com.apimocktle.exporter.model.ApiEndpoint
import com.apimocktle.exporter.model.HttpMethod
import com.apimocktle.exporter.model.httpMetadata
import com.apimocktle.exporter.model.path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dashboard tree grouping: module → class (annotation display name) → endpoints.
 */
class DashboardGroupingTest {

    private fun endpoint(
        path: String,
        method: HttpMethod,
        className: String,
        projectModule: String? = null,
        classTag: String? = null
    ) = ApiEndpoint(
        name = path,
        className = className,
        projectModule = projectModule,
        classTag = classTag,
        metadata = httpMetadata(path = path, method = method)
    )

    @Test
    fun `multi module project groups by maven module then class display name`() {
        val endpoints = listOf(
            endpoint("/pay/callback/v2", HttpMethod.POST, "com.acme.pay.controller.PayCallbackController", "demo-pay", "微信支付回调V2"),
            endpoint("/pay/callback/records", HttpMethod.GET, "com.acme.pay.controller.PayCallbackController", "demo-pay", "微信支付回调V2"),
            endpoint("/pay/order/list", HttpMethod.GET, "com.acme.pay.controller.PayOrderController", "demo-pay", "管理后台 - 支付订单"),
            endpoint("/pay/refund/notify", HttpMethod.GET, "com.acme.pay.controller.RefundNotifyController", "demo-pay", "退款通知"),
            endpoint("/user/list", HttpMethod.GET, "com.acme.user.controller.UserController", "demo-user", "用户管理"),
            endpoint("/health", HttpMethod.GET, "com.acme.user.controller.HealthController", "demo-user", null)
        )

        val groups = DashboardGrouping.group(endpoints)

        assertEquals(listOf("demo-pay", "demo-user"), groups.map { it.module })
        val pay = groups.first { it.module == "demo-pay" }
        assertEquals(3, pay.classes.size)
        assertEquals(setOf("微信支付回调V2", "管理后台 - 支付订单", "退款通知"), pay.classes.map { it.label }.toSet())
        val callback = pay.classes.first { it.label == "微信支付回调V2" }
        assertEquals(listOf("/pay/callback/records", "/pay/callback/v2"), callback.endpoints.map { it.path })

        val user = groups.first { it.module == "demo-user" }
        assertEquals(setOf("用户管理", "HealthController"), user.classes.map { it.label }.toSet())
    }

    @Test
    fun `single module project uses the package derived module and keeps the class level`() {
        val endpoints = listOf(
            endpoint("/a", HttpMethod.GET, "com.acme.pay.controller.AController", "root-app", null),
            endpoint("/b", HttpMethod.GET, "com.acme.pay.controller.BController", "root-app", "支付")
        )

        val groups = DashboardGrouping.group(endpoints)

        assertEquals(1, groups.size)
        assertEquals("pay", groups[0].module)
        assertEquals(setOf("AController", "支付"), groups[0].classes.map { it.label }.toSet())
    }

    @Test
    fun `controllers sharing a display name share one class group`() {
        val endpoints = listOf(
            endpoint("/pay/a", HttpMethod.GET, "com.acme.pay.PayController", "demo-pay", "支付"),
            endpoint("/pay/b", HttpMethod.GET, "com.acme.pay.RefundController", "demo-pay", "支付")
        )

        val groups = DashboardGrouping.group(endpoints)

        assertEquals(1, groups[0].classes.size)
        assertEquals("支付", groups[0].classes[0].label)
        assertEquals(2, groups[0].classes[0].endpoints.size)
    }

    @Test
    fun `endpoints without module or package fall into an unnamed module group`() {
        val endpoints = listOf(
            endpoint("/x", HttpMethod.GET, "OnlySimpleName", null, null)
        )

        val groups = DashboardGrouping.group(endpoints)

        assertEquals(1, groups.size)
        assertEquals("", groups[0].module)
        assertTrue(groups[0].classes.any { it.label == "OnlySimpleName" })
    }
}
