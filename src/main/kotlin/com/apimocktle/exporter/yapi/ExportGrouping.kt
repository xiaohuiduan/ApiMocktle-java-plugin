package com.apimocktle.exporter.yapi

/**
 * Pure grouping rules for the nested export layout: module → class → method.
 *
 * The class folder is named after the class-level annotation display name
 * (`@Api(tags = "…")` / `@Tag(name = "…")`), falling back to the simple class
 * name. The first-level module follows the same rule as the OpenIDEA plugin:
 * multi-module projects use the Maven module name, single-module projects the
 * package-derived feature module; each falls back to the other.
 */
object ExportGrouping {
    private val BOILERPLATE = setOf(
        "controller", "controllers", "api", "web", "rest", "module", "modules",
        "admin", "app", "internal", "service", "impl", "vo", "dto"
    )

    /** The coordinates of one endpoint in the nested layout. */
    data class Target(
        val module: String,
        val classLabel: String,
        val legacyClass: String
    ) {
        val display: String get() = if (module.isEmpty()) classLabel else "$module/$classLabel"
    }

    /** Package part of a qualified class name (`com.acme.PayController` → `com.acme`). */
    fun packageOf(qualifiedClassName: String?): String {
        val name = qualifiedClassName?.trim().orEmpty()
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else ""
    }

    /** Simple class name from a qualified name; `anonymous` when absent. */
    fun simpleClassName(qualifiedClassName: String?): String {
        val name = qualifiedClassName?.trim().orEmpty()
        return name.substringAfterLast('.').ifEmpty { "anonymous" }
    }

    /** Longest common whole-segment prefix of the given packages. */
    fun sharedPackagePrefix(packages: List<String>): List<String> {
        val all = packages.map { it.split('.').filter(String::isNotEmpty) }
        val first = all.firstOrNull() ?: return emptyList()
        var shared = first
        for (segments in all.drop(1)) {
            var i = 0
            while (i < shared.size && i < segments.size && shared[i] == segments[i]) i++
            shared = shared.take(i)
        }
        return shared
    }

    /**
     * Package-derived feature module: first non-boilerplate segment after the
     * shared prefix; when the shared prefix is the whole package (single-package
     * project), the most specific non-boilerplate segment instead.
     */
    fun packageModule(packageName: String, shared: List<String>): String {
        val segments = packageName.split('.').filter(String::isNotEmpty)
        val rest = segments.drop(minOf(shared.size, segments.size))
        return if (rest.isEmpty()) {
            segments.asReversed().firstOrNull { it !in BOILERPLATE } ?: segments.lastOrNull().orEmpty()
        } else {
            rest.firstOrNull { it !in BOILERPLATE } ?: rest.firstOrNull().orEmpty()
        }
    }

    /** A project is multi-module when at least two distinct non-empty Maven module names appear. */
    fun isMultiModule(projectModules: List<String>): Boolean =
        projectModules.map { it.trim() }.filter { it.isNotEmpty() }.distinct().size >= 2

    /**
     * Multi-module projects use the Maven module name, single-module projects
     * the package-derived feature module; each falls back to the other.
     */
    fun moduleName(projectModule: String, packageModule: String, multiModule: Boolean): String {
        val first = if (multiModule) projectModule else packageModule
        val second = if (multiModule) packageModule else projectModule
        return first.trim().ifEmpty { second.trim() }
    }

    /** Class folder name: annotation display name when present, else the simple class name. */
    fun classLabel(displayName: String?, qualifiedClassName: String?): String =
        displayName?.trim()?.takeIf { it.isNotEmpty() } ?: simpleClassName(qualifiedClassName)

    fun target(
        projectModule: String,
        packageModule: String,
        multiModule: Boolean,
        displayName: String?,
        qualifiedClassName: String?
    ): Target = Target(
        module = moduleName(projectModule, packageModule, multiModule),
        classLabel = classLabel(displayName, qualifiedClassName),
        legacyClass = simpleClassName(qualifiedClassName)
    )
}
