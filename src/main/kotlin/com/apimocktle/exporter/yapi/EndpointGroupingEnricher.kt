package com.apimocktle.exporter.yapi

import com.apimocktle.core.threading.read
import com.apimocktle.exporter.model.ApiEndpoint
import com.apimocktle.logging.IdeaLog
import com.apimocktle.psi.helper.ApiMetadataResolver
import com.apimocktle.psi.helper.UnifiedDocHelper
import com.apimocktle.rule.engine.RuleEngine
import com.apimocktle.util.ide.MavenHelper
import com.apimocktle.util.ide.ModuleHelper
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass

/**
 * Fills [ApiEndpoint.projectModule] and [ApiEndpoint.classTag] right after a scan.
 *
 * The dashboard tree and the YApi exporter must group interfaces the same way
 * (module → class display name → method). Resolving the two coordinates once,
 * on the background thread that already owns the PSI, keeps the dashboard's
 * EDT tree building cheap and lets the exporter reuse the result.
 */
object EndpointGroupingEnricher : IdeaLog {

    suspend fun enrich(project: Project, endpoints: List<ApiEndpoint>): List<ApiEndpoint> {
        if (endpoints.isEmpty()) return endpoints
        return runCatching { doEnrich(project, endpoints) }.getOrElse { error ->
            LOG.warn("Endpoint grouping enrichment failed: ${error.message}")
            endpoints
        }
    }

    private suspend fun doEnrich(project: Project, endpoints: List<ApiEndpoint>): List<ApiEndpoint> {
        val engine = RuleEngine.getInstance(project)
        val resolver = ApiMetadataResolver(engine, UnifiedDocHelper.getInstance(project))
        val byClass = HashMap<PsiClass, ClassInfo>()
        val result = ArrayList<ApiEndpoint>(endpoints.size)
        for (endpoint in endpoints) {
            val psiClass = endpoint.sourceClass
            if (psiClass == null) {
                result.add(endpoint)
                continue
            }
            val info = byClass.getOrPut(psiClass) {
                ClassInfo(
                    tag = runCatching { resolver.resolveClassTag(psiClass) }.getOrNull(),
                    module = runCatching { projectModuleOf(endpoint) }.getOrNull()
                )
            }
            result.add(
                endpoint.copy(
                    projectModule = info.module ?: endpoint.projectModule,
                    classTag = info.tag ?: endpoint.classTag
                )
            )
        }
        return result
    }

    /**
     * The endpoint's Maven module label: artifactId first, then the IDE module
     * name; empty when neither can be resolved. Also used by the exporter as
     * the fallback for endpoints that did not come through a scan.
     */
    internal suspend fun projectModuleOf(endpoint: ApiEndpoint): String {
        val sourceClass = endpoint.sourceClass
        if (sourceClass != null) {
            val artifact = runCatching { read { MavenHelper.getMavenId(sourceClass)?.artifactId } }.getOrNull()
            if (!artifact.isNullOrBlank()) return artifact.trim()
        }
        val element = endpoint.sourceClass ?: endpoint.sourceMethod ?: return ""
        return runCatching { ModuleHelper.resolveModuleName(element) }.getOrNull()?.trim().orEmpty()
    }

    private data class ClassInfo(val tag: String?, val module: String?)
}
