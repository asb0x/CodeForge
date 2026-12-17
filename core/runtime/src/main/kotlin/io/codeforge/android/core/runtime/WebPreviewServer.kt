package io.codeforge.android.core.runtime

import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tier 3 local preview HTTP server bound strictly to `127.0.0.1` on an ephemeral random port.
 * Serves SAF or local project files and injects an SSE live-reload script into HTML documents.
 */
@Singleton
class WebPreviewServer @Inject constructor(
    private val fileRepository: ProjectFileRepository,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val serverScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var activeRoot: ProjectRoot? = null
    private val reloadEvents = MutableSharedFlow<Long>(extraBufferCapacity = 16)

    @Volatile
    var currentUrl: String? = null
        private set

    suspend fun start(root: ProjectRoot, entryFile: String = "index.html"): String =
        withContext(dispatchers.io) {
            stop()
            activeRoot = root
            val created = serverScope.embeddedServer(CIO, port = 0, host = "127.0.0.1") {
                routing {
                    get("/__codeforge_reload") {
                        call.respondTextWriter(contentType = ContentType.Text.EventStream) {
                            write("data: connected\n\n")
                            flush()
                            reloadEvents.collectLatest { ts ->
                                write("data: reload:$ts\n\n")
                                flush()
                            }
                        }
                    }
                    get("/{path...}") {
                        val currentRoot = activeRoot
                        if (currentRoot == null) {
                            call.respondText("No active project", status = HttpStatusCode.NotFound)
                            return@get
                        }
                        val reqPath = call.parameters.getAll("path")?.joinToString("/")?.ifBlank { entryFile } ?: entryFile
                        val node = findNodeByRelativePath(currentRoot, reqPath)
                        if (node == null || node.isDirectory) {
                            call.respondText("Not found: $reqPath", status = HttpStatusCode.NotFound)
                            return@get
                        }
                        val bytesRes = fileRepository.readBytes(node.uriString)
                        if (bytesRes !is AppResult.Success) {
                            call.respondText("Failed to read $reqPath", status = HttpStatusCode.InternalServerError)
                            return@get
                        }
                        val contentType = contentTypeFor(reqPath)
                        if (contentType == ContentType.Text.Html) {
                            val html = injectReloadScript(bytesRes.value.toString(Charsets.UTF_8))
                            call.respondText(html, contentType = ContentType.Text.Html)
                        } else {
                            call.respondBytes(bytesRes.value, contentType = contentType)
                        }
                    }
                }
            }
            created.start(wait = false)
            val boundPort = created.engine.resolvedConnectors().firstOrNull()?.port ?: 0
            server = created
            val url = "http://127.0.0.1:$boundPort/$entryFile"
            currentUrl = url
            url
        }

    fun notifyFileChanged() {
        reloadEvents.tryEmit(System.currentTimeMillis())
    }

    fun stop() {
        runCatching { server?.stop(100, 300) }
        server = null
        currentUrl = null
    }

    private suspend fun findNodeByRelativePath(root: ProjectRoot, relPath: String): ProjectNode? {
        val segments = relPath.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        var parentUri = root.rootUriString
        var relPrefix = ""
        for (i in segments.indices) {
            val target = segments[i]
            val children = (fileRepository.listChildren(parentUri, relPrefix) as? AppResult.Success)
                ?.value.orEmpty()
            val match = children.firstOrNull { it.name == target } ?: return null
            if (i == segments.lastIndex) return match
            if (!match.isDirectory) return null
            parentUri = match.uriString
            relPrefix = match.relativePath
        }
        return null
    }

    private fun contentTypeFor(path: String): ContentType = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> ContentType.Text.Html
        "css" -> ContentType.Text.CSS
        "js", "mjs" -> ContentType.Application.JavaScript
        "json" -> ContentType.Application.Json
        "svg" -> ContentType.Image.SVG
        "png" -> ContentType.Image.PNG
        "jpg", "jpeg" -> ContentType.Image.JPEG
        else -> ContentType.Text.Plain
    }

    private fun injectReloadScript(html: String): String {
        val script = """
            <script>
              (function() {
                try {
                  var es = new EventSource('/__codeforge_reload');
                  es.onmessage = function(e) {
                    if (e.data && e.data.indexOf('reload:') === 0) location.reload();
                  };
                } catch (_) {}
              })();
            </script>
        """.trimIndent()
        return if ("</body>" in html) html.replace("</body>", "$script\n</body>") else html + "\n" + script
    }
}
