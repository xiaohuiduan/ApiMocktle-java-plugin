package com.apimocktle.exporter.yapi

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.apimocktle.core.threading.swing
import com.apimocktle.exporter.ApiExporter
import com.apimocktle.exporter.model.*
import com.apimocktle.exporter.yapi.model.YapiProjectInfo
import com.apimocktle.i18n.ApiMocktleBundle
import com.apimocktle.psi.helper.ApiMetadataResolver
import com.apimocktle.psi.helper.UnifiedDocHelper
import com.apimocktle.rule.RuleKeys
import com.apimocktle.rule.engine.RuleEngine
import com.apimocktle.settings.SettingBinder
import com.apimocktle.settings.YapiExportMode
import com.apimocktle.util.markdown.MarkdownRender
import com.intellij.openapi.ui.Messages
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.DefaultComboBoxModel

@Service(Service.Level.PROJECT)
class YapiExporter internal constructor(
    private val project: Project,
    private val clientProvider: YapiApiClientProvider
) : ApiExporter {

    constructor(project: Project) : this(project, DefaultYapiApiClientProvider(project))

    override val format: ExportFormat = ExportFormat.YAPI

    private val settingBinder by lazy { SettingBinder.getInstance(project) }

    companion object {
        fun getInstance(project: Project): YapiExporter {
            return project.getService(YapiExporter::class.java)
        }
    }

    override suspend fun export(context: ExportContext): ExportResult {
        val initResult = runCatching { clientProvider.init() }
        if (initResult.isFailure) {
            return ExportResult.Error(initResult.exceptionOrNull()?.message ?: ApiMocktleBundle.message("error.export.failed"))
        }
        if (!initResult.getOrThrow()) {
            return ExportResult.Error(ApiMocktleBundle.message("error.yapi.tokenNotConfigured"))
        }

        val serverUrl = clientProvider.serverUrl
        val usingDefaultServer = serverUrl == DefaultYapiSettingsHelper.DEFAULT_YAPI_SERVER_URL
        val engine = RuleEngine.getInstance(project)
        engine.evaluate(RuleKeys.YAPI_EXPORT_BEFORE)

        // Resolve project list
        val client = clientProvider.getClient("") // temp client for listing
        val projectsResult = client.listProjects()
        val projects = projectsResult.getOrNull()
            ?: return ExportResult.Error(projectsResult.errorMessage() ?: ApiMocktleBundle.message("error.yapi.projectListFailed"))

        if (projects.isEmpty()) {
            return ExportResult.Error(ApiMocktleBundle.message("error.yapi.noAccessibleProjects"))
        }

        // Show project selection dialog
        val selectedProjectId = selectProject(projects)
            ?: return ExportResult.Error(ApiMocktleBundle.message("error.yapi.noProjectSelected"))

        val projectClient = clientProvider.getClient(selectedProjectId)
        return exportToProject(context, projectClient, serverUrl, selectedProjectId, usingDefaultServer)
    }

    /**
     * Exports [context]'s endpoints into [selectedProjectId]. Split from [export]
     * so the upload loop can be exercised with an in-memory client in tests
     * without the project-selection dialog.
     */
    internal suspend fun exportToProject(
        context: ExportContext,
        projectClient: YapiApiClient,
        serverUrl: String,
        selectedProjectId: String,
        usingDefaultServer: Boolean
    ): ExportResult {
        val settings = settingBinder.read()
        val engine = RuleEngine.getInstance(project)
        val mockRules = MockRuleLoader.getInstance(project).getMockRules()
        val formatter = YapiFormatter(
            reqBodyJson5 = settings.yapiReqBodyJson5,
            resBodyJson5 = settings.yapiResBodyJson5,
            mockRules = mockRules,
            markdownRender = MarkdownRender.getInstance(project)
        )

        var successCount = 0
        var failCount = 0
        val errors = mutableListOf<String>()
        val exportedCarts = mutableMapOf<String, String>()

        val indicator = context.indicator
        val totalEndpoints = context.endpointsToExport.size
        var processedCount = 0

        val docHelper = UnifiedDocHelper.getInstance(project)
        val metadataResolver = ApiMetadataResolver(engine, docHelper)

        val exportMode = runCatching { YapiExportMode.valueOf(settings.yapiExportMode) }
            .getOrDefault(YapiExportMode.ALWAYS_UPDATE)

        val updateConfirmation = DefaultUpdateConfirmation(project, exportMode, projectClient)

        // Group endpoints as 模块 → 类（@Api(tags)/@Tag 显示名）→ 方法. The Maven
        // module name and package-derived feature module are resolved once per
        // endpoint before the loop; the category menu is loaded once as well.
        val allEndpoints = context.endpointsToExport
        val packages = allEndpoints.map { ExportGrouping.packageOf(it.className) }
        val sharedPrefix = ExportGrouping.sharedPackagePrefix(packages)
        // The scanner already resolved these for the dashboard; only endpoints
        // that bypassed it (tests, older cached objects) need the fallback.
        val projectModules = allEndpoints.map { endpoint ->
            endpoint.projectModule?.trim()?.takeIf { it.isNotEmpty() }
                ?: EndpointGroupingEnricher.projectModuleOf(endpoint)
        }
        val multiModule = ExportGrouping.isMultiModule(projectModules)
        val cartsResult = projectClient.listCarts()
        val cartList = cartsResult.getOrNull()
            ?: return ExportResult.Error(cartsResult.errorMessage() ?: ApiMocktleBundle.message("error.yapi.cartListFailed"))
        val folderResolver = YapiFolderResolver(projectClient, cartList.items, cartList.hierarchical)

        for ((index, endpoint) in allEndpoints.withIndex()) {
            indicator?.checkCanceled()
            indicator?.text = endpoint.name ?: endpoint.path
            indicator?.fraction = processedCount.toDouble() / totalEndpoints

            try {
                val packageModule = ExportGrouping.packageModule(packages[index], sharedPrefix)
                val displayTag = endpoint.classTag?.takeIf { it.isNotBlank() }
                    ?: endpoint.sourceClass?.let {
                        runCatching { metadataResolver.resolveClassTag(it) }.getOrNull()
                    }
                val target = ExportGrouping.target(
                    projectModule = projectModules[index],
                    packageModule = packageModule,
                    multiModule = multiModule,
                    displayName = displayTag,
                    qualifiedClassName = endpoint.className
                )
                val yapiDoc = formatter.formatWithMock(endpoint)
                val psiElement = endpoint.sourceMethod ?: endpoint.sourceClass

                psiElement?.let {
                    engine.evaluate(RuleKeys.YAPI_SAVE_BEFORE, it) { ctx ->
                        ctx.setExt("yapiInfo", yapiDoc)
                        ctx.setExt("endpoint", endpoint)
                    }
                }

                val outcome = NestedYapiUploader.upload(
                    client = projectClient,
                    resolver = folderResolver,
                    target = target,
                    doc = yapiDoc,
                    confirmation = updateConfirmation
                )
                val catId = outcome.catId
                if (catId == null) {
                    failCount++
                    errors.add(ApiMocktleBundle.message("error.export.endpointDetail", endpoint.name ?: endpoint.path,
                        outcome.response.errorMessage() ?: ApiMocktleBundle.message("error.yapi.cartUnresolved", target.display)))
                    processedCount++
                    continue
                }
                val result = outcome.response

                psiElement?.let {
                    engine.evaluate(RuleKeys.YAPI_SAVE_AFTER, it) { ctx ->
                        ctx.setExt("yapiInfo", yapiDoc)
                        ctx.setExt("endpoint", endpoint)
                        ctx.setExt("result", result)
                    }
                }

                if (result.isSuccess) {
                    successCount++
                    if (catId !in exportedCarts) {
                        exportedCarts[target.display] = YapiUrls.cartUrl(serverUrl, selectedProjectId, catId)
                    }
                } else {
                    failCount++
                    result.errorMessage()?.let { errors.add("${endpoint.name}: $it") }
                }
            } catch (e: Exception) {
                failCount++
                errors.add("${endpoint.name}: ${e.message}")
            }
            processedCount++
        }

        val metadata = if (exportedCarts.isNotEmpty()) {
            YapiExportMetadata(exportedCarts, usingDefaultServer, errors)
        } else null

        return when {
            failCount == 0 && successCount > 0 -> ExportResult.Success(
                count = successCount,
                target = "$serverUrl (ApiMocktle)",
                metadata = metadata
            )
            successCount == 0 && failCount > 0 -> ExportResult.Error(
                ApiMocktleBundle.message("error.export.allFailed", errors.take(5).joinToString("\n"))
            )
            successCount > 0 -> ExportResult.Success(
                count = successCount,
                target = ApiMocktleBundle.message("error.export.partialTarget", "$serverUrl (ApiMocktle)", failCount),
                metadata = metadata
            )
            else -> ExportResult.Error(ApiMocktleBundle.message("error.export.noExportableEndpoints"))
        }
    }

    /**
     * Shows a combo box dialog for project selection.
     * Supports keyboard search filtering.
     */
    private suspend fun selectProject(projects: List<YapiProjectInfo>): String? {
        return swing {
            var selected: YapiProjectInfo? = null
            val comboBox = ComboBox(DefaultComboBoxModel(projects.toTypedArray())).apply {
                renderer = object : ListCellRenderer<YapiProjectInfo> {
                    private val label = JLabel()
                    override fun getListCellRendererComponent(
                        list: JList<out YapiProjectInfo>?,
                        value: YapiProjectInfo,
                        index: Int,
                        isSelected: Boolean,
                        cellHasFocus: Boolean
                    ): Component {
                        label.text = "${value.name}  (${value.id.take(8)}...)"
                        if (isSelected) {
                            label.background = list?.selectionBackground
                            label.foreground = list?.selectionForeground
                        } else {
                            label.background = list?.background
                            label.foreground = list?.foreground
                        }
                        label.isOpaque = true
                        return label
                    }
                }
                isEditable = true
                toolTipText = ApiMocktleBundle.message("dashboard.project.search.tooltip")
            }
            val dialog = object : DialogWrapper(project) {
                init { title = ApiMocktleBundle.message("dashboard.project.select.title"); init() }
                override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, 8)).apply {
                    add(JLabel(ApiMocktleBundle.message("dashboard.project.select.label")), BorderLayout.NORTH)
                    add(comboBox, BorderLayout.CENTER)
                }
            }
            if (dialog.showAndGet()) {
                selected = comboBox.selectedItem as? YapiProjectInfo
            }
            selected?.id
        }
    }

    override suspend fun handleExportResult(
        project: Project,
        result: ExportResult.Success,
        outputConfig: OutputConfig
    ): Boolean {
        val metadata = result.metadata as? YapiExportMetadata ?: return false
        swing {
            val content = buildString {
                append(ApiMocktleBundle.message("notification.export.success.count", result.count))
                if (metadata.usedDefaultServer) {
                    append("\n" + ApiMocktleBundle.message("notification.export.success.defaultServer", DefaultYapiSettingsHelper.DEFAULT_YAPI_SERVER_URL))
                }
                if (metadata.failures.isNotEmpty()) {
                    append(ApiMocktleBundle.message("notification.export.success.failures", metadata.failures.size))
                    append(metadata.failures.take(5).joinToString("\n"))
                    if (metadata.failures.size > 5) append("\n…")
                }
            }
            val type = if (metadata.failures.isEmpty()) {
                com.intellij.notification.NotificationType.INFORMATION
            } else {
                com.intellij.notification.NotificationType.WARNING
            }
            val notification = com.intellij.notification.Notification(
                "ApiMocktle Notifications",
                ApiMocktleBundle.message("notification.export.title"),
                content,
                type
            )
            for ((cartName, cartUrl) in metadata.cartLinks) {
                notification.addAction(object : com.intellij.notification.NotificationAction(cartName) {
                    override fun actionPerformed(
                        e: com.intellij.openapi.actionSystem.AnActionEvent,
                        notification: com.intellij.notification.Notification
                    ) {
                        com.intellij.ide.BrowserUtil.browse(cartUrl)
                    }
                })
            }
            com.intellij.notification.Notifications.Bus.notify(notification, project)
        }
        return true
    }
}

class YapiExportMetadata(
    val cartLinks: Map<String, String>,
    val usedDefaultServer: Boolean = false,
    val failures: List<String> = emptyList()
) : ExportMetadata {
    override fun formatDisplay(): String {
        return cartLinks.entries.joinToString("\n") { (name, url) -> "$name: $url" }
    }
}
