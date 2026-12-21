package com.apimocktle.exporter.yapi

import com.apimocktle.exporter.yapi.model.YapiCart

/**
 * Resolves the module → class folder chain for one export run.
 *
 * The category menu is loaded once by the caller; folders are matched by
 * (parent id, name) from a local cache and the menu, and created through
 * `add_cat` with `parent_id` on servers that expose `parentId` (ApiMocktle's
 * nested-folder extension). Plain YApi servers keep the old flat category
 * behaviour: name = simple class name, matched by name only.
 */
class YapiFolderResolver(
    private val client: YapiApiClient,
    carts: List<YapiCart>,
    val hierarchical: Boolean
) {
    private val items = carts.toMutableList()
    private val cache = mutableMapOf<String, String>()
    private val managedModules = mutableSetOf<String>()

    private fun key(parentId: String?, name: String): String = "${parentId.orEmpty()}\u0000$name"

    private fun find(parentId: String?, name: String): String? {
        val k = key(parentId, name)
        cache[k]?.takeIf { it.isNotEmpty() }?.let { return it }
        val found = items.firstOrNull { it.id.isNotEmpty() && it.name == name && it.parentId == parentId }?.id
        if (found != null) cache[k] = found
        return found
    }

    /** Resolves the folder `name` under `parentId`, creating it when missing. */
    suspend fun resolve(parentId: String?, name: String): String? {
        find(parentId, name)?.let { return it }
        val created = client.createCart(name, "", parentId).getOrNull() ?: return null
        if (created.id.isEmpty()) return null
        items.add(created.copy(parentId = parentId))
        cache[key(parentId, name)] = created.id
        return created.id
    }

    /** Old flat mode: match by name only (plain YApi servers have no parents). */
    suspend fun resolveFlat(name: String): String? {
        val k = key(null, name)
        cache[k]?.takeIf { it.isNotEmpty() }?.let { return it }
        val existing = items.firstOrNull { it.id.isNotEmpty() && it.name == name }?.id
        if (existing != null) {
            cache[k] = existing
            return existing
        }
        val created = client.createCart(name, "", null).getOrNull() ?: return null
        if (created.id.isEmpty()) return null
        items.add(created.copy(parentId = null))
        cache[k] = created.id
        return created.id
    }

    /** Resolves the target folder id for an endpoint's coordinates. */
    suspend fun resolveTarget(target: ExportGrouping.Target): String? {
        if (!hierarchical) return resolveFlat(target.legacyClass)
        val moduleId = if (target.module.isEmpty()) {
            null
        } else {
            resolve(null, target.module)?.also { managedModules.add(it) } ?: return null
        }
        return resolve(moduleId, target.classLabel)
    }

    /**
     * The old flat category (root, name = simple class name) that may still hold
     * the interface from an earlier plugin version, excluding the target folder
     * and module folders managed in this run.
     */
    fun legacyCartId(target: ExportGrouping.Target, targetCatId: String): String? {
        if (!hierarchical) return null
        return items.firstOrNull {
            it.parentId == null &&
                it.id.isNotEmpty() &&
                it.name == target.legacyClass &&
                it.id != targetCatId &&
                it.id !in managedModules
        }?.id
    }
}
