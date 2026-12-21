package com.apimocktle.dashboard

import com.apimocktle.exporter.model.ApiEndpoint
import com.apimocktle.exporter.model.httpMetadata
import com.apimocktle.exporter.model.path
import com.apimocktle.exporter.yapi.ExportGrouping

/**
 * Pure grouping for the dashboard tree: module → class (annotation display name)
 * → endpoints, using the same rules as the nested YApi export.
 */
object DashboardGrouping {

    data class ClassGroup(val label: String, val endpoints: List<ApiEndpoint>)

    /** [module] is empty for endpoints that have neither a Maven nor a package module. */
    data class ModuleGroup(val module: String, val classes: List<ClassGroup>) {
        val endpointCount: Int get() = classes.sumOf { it.endpoints.size }
    }

    fun group(endpoints: List<ApiEndpoint>): List<ModuleGroup> {
        if (endpoints.isEmpty()) return emptyList()
        val packages = endpoints.map { ExportGrouping.packageOf(it.className) }
        val sharedPrefix = ExportGrouping.sharedPackagePrefix(packages)
        val projectModules = endpoints.map { it.projectModule.orEmpty() }
        val multiModule = ExportGrouping.isMultiModule(projectModules)

        val byModule = LinkedHashMap<String, MutableList<Pair<ApiEndpoint, ExportGrouping.Target>>>()
        endpoints.forEachIndexed { index, endpoint ->
            val packageModule = ExportGrouping.packageModule(packages[index], sharedPrefix)
            val target = ExportGrouping.target(
                projectModule = projectModules[index],
                packageModule = packageModule,
                multiModule = multiModule,
                displayName = endpoint.classTag,
                qualifiedClassName = endpoint.className
            )
            byModule.getOrPut(target.module) { mutableListOf() }.add(endpoint to target)
        }

        val named = byModule.keys.filter { it.isNotBlank() }.sorted()
        val ordered = named + if (byModule.containsKey("")) listOf("") else emptyList()
        return ordered.map { module ->
            val entries = byModule.getValue(module)
            val classes = entries
                .groupBy { it.second.classLabel }
                .toSortedMap()
                .map { (label, list) ->
                    ClassGroup(
                        label = label,
                        endpoints = list.map { it.first }.sortedWith(
                            compareBy<ApiEndpoint>({ it.path }, { it.httpMetadata?.method?.name.orEmpty() })
                        )
                    )
                }
            ModuleGroup(module, classes)
        }
    }
}
