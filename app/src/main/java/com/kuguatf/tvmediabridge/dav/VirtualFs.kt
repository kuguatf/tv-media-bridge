package com.kuguatf.tvmediabridge.dav

import com.kuguatf.tvmediabridge.cloud.CloudProvider
import com.kuguatf.tvmediabridge.cloud.RemoteEntry

/**
 * 一个**挂载点** 的运行时绑定：配置 + 它的 provider。
 * [name] 是虚拟路径的一级目录名（如 "quark"、"jianguoyun"）。
 */
data class Mount(
    val name: String,
    val provider: CloudProvider,
)

/**
 * 把多个 [Mount] 拼成一棵虚拟目录树：`/dav/<mount>/...`。
 *
 * 关键约束（spec 用户故事 33 / ADR 0006 的精神）：**单个挂载点拉取失败，
 * 不能拖垮根目录或其它挂载点**——失败的挂载点在根里仍列出，只是进它的时候
 * 返回可诊断的错误体。
 */
class VirtualFs(
    private val mounts: List<Mount>,
) {

    /** 根目录 `/dav/` 的子条目 = 所有挂载点（即便 provider 已失效也列出）。 */
    fun rootEntries(): List<RemoteEntry> = mounts.map {
        RemoteEntry(
            name = it.name,
            ref = it.name,
            isDir = true,
            size = 0,
            modifiedAt = 0,
        )
    }

    /**
     * 列出 `/dav/<mount>/<path>/` 的子条目。
     *
     * innerPath 支持两种形态：
     * - **fid 链**（旧）：`/dav/local/<fid1>/<fid2>/...`，直接取最后一段 fid 调 provider.list()
     * - **文件名路径**（新，与 AList 一致）：`/dav/local/来自：分享/G-功.ID/s03/`
     *   从根逐层 list 并按 displayname 匹配，拿到真实 fid 后再 list 最后一级。
     *
     * @return 成功返回条目列表；挂载点不存在返回 [LookupError.NotFound]；
     *         provider 抛错返回 [LookupError.Upstream]。
     */
    suspend fun list(path: DavPath): Result {
        val mount = mounts.firstOrNull { it.name == path.mount }
            ?: return Result.Error(LookupError.NotFound("挂载点不存在: ${path.mount}"))

        val folderRef = resolveFolderRef(mount, path.innerPath)
            ?: return Result.Error(LookupError.NotFound("路径不存在: ${path.innerPath}"))
        return runCatching {
            mount.provider.list(folderRef)
        }.fold(
            onSuccess = { Result.Ok(it) },
            onFailure = { Result.Error(LookupError.Upstream(it)) },
        )
    }

    /**
     * 把 innerPath 解析成 provider 认识的 folderRef（fid）。
     * - 空 → "0"（根）
     * - 纯 fid（最后一段是 32 位 hex）→ 直接用
     * - 文件名路径 → 从根逐层 list 并按名字匹配，拿到最后一段的 fid
     */
    private suspend fun resolveFolderRef(mount: Mount, innerPath: String): String? {
        val trimmed = innerPath.trim('/')
        if (trimmed.isEmpty()) return "0"

        val segments = trimmed.split('/').filter { it.isNotEmpty() }
        val last = segments.last()

        // 纯 fid 形态：32 位 hex，直接信任
        if (last.matches(Regex("^[0-9a-f]{32}$"))) return last

        // 文件名路径：从根逐层匹配
        var currentFid = "0"
        for (seg in segments) {
            val entries = runCatching { mount.provider.list(currentFid) }.getOrNull()
                ?: return null
            val matched = entries.find { it.name == seg }
                ?: return null
            currentFid = matched.ref
        }
        return currentFid
    }

    /** 取单条元信息（用于 Depth:0 或 HEAD）。innerPath 是 fid 链，取最后一段。
     *  若最后一段不是 fid（是文件名，客户端用 displayname 拼 URL），回退到在父目录 list 里按名字找。 */
    suspend fun stat(path: DavPath): Result {
        val mount = mounts.firstOrNull { it.name == path.mount }
            ?: return Result.Error(LookupError.NotFound("挂载点不存在: ${path.mount}"))
        val ref = path.innerPath.trim('/').substringAfterLast('/')
        // 先直接 stat（fid 情况）
        val direct = runCatching { mount.provider.stat(ref) }.getOrNull()
        if (direct != null && direct.name != ref) {
            // name 与 ref 不同，说明 provider 真的查了库，返回结果
            return Result.Ok(listOf(direct))
        }
        // name == ref 说明 provider 没查库（QuarkProvider.stat 是 stub）。
        // 回退：在父目录 list 里按名字找这个条目。
        val parentPath = path.innerPath.trim('/').substringBeforeLast('/', "")
        val parentFid = if (parentPath.isBlank()) "0" else parentPath.substringAfterLast('/')
        val siblings = runCatching { mount.provider.list(parentFid) }.getOrNull() ?: return Result.Ok(listOf(direct!!))
        val matched = siblings.find { it.name == ref || it.ref == ref }
        return Result.Ok(listOf(matched ?: direct!!))
    }

    /** 解析一个文件为可播放目标（GET 文件时 302 直连用）。innerPath 是 fid 链，取最后一段。
     *  若最后一段是文件名而非 fid，回退到在父目录 list 里按名字找真 fid。 */
    suspend fun resolve(path: DavPath): ResolveResult {
        val mount = mounts.firstOrNull { it.name == path.mount }
            ?: return ResolveResult.Error(LookupError.NotFound("挂载点不存在: ${path.mount}"))

        // 用 resolveFolderRef 逐层解析文件名路径，拿到真实 fid
        val realFid = resolveFolderRef(mount, path.innerPath)
            ?: return ResolveResult.Error(LookupError.NotFound("路径不存在: ${path.innerPath}"))
        val direct = runCatching { mount.provider.resolve(realFid) }
        return if (direct.isSuccess) {
            ResolveResult.Ok(direct.getOrThrow())
        } else {
            ResolveResult.Error(LookupError.Upstream(direct.exceptionOrNull() ?: IllegalStateException("resolve failed")))
        }
    }

    sealed interface ResolveResult {
        data class Ok(val target: com.kuguatf.tvmediabridge.cloud.StreamTarget) : ResolveResult
        data class Error(val error: LookupError) : ResolveResult
    }

    sealed interface Result {
        data class Ok(val entries: List<RemoteEntry>) : Result
        data class Error(val error: LookupError) : Result
    }

    sealed interface LookupError {
        data class NotFound(val message: String) : LookupError
        data class Upstream(val cause: Throwable) : LookupError
    }
}

/**
 * 解析后的 WebDAV 虚拟路径。`/dav/<mount>/<inner/path>`。
 * 例：`/dav/jianguoyun/电视剧/xx.mp4` → mount="jianguoyun", innerPath="电视剧/xx.mp4"
 */
data class DavPath(
    val mount: String,
    val innerPath: String,
) {
    companion object {
        /**
         * 把 `/dav/...` 的 URL path 解析成 [DavPath]。
         * 返回 null 表示 `/dav/` 根（无子路径）。
         */
        fun fromUrlPath(urlPath: String): DavPath? {
            val trimmed = urlPath.trim('/')
            // trimmed = "dav" → 根
            // trimmed = "dav/mount" → mount 根目录
            // trimmed = "dav/mount/a/b" → mount 的 a/b
            if (!trimmed.startsWith("dav")) return null
            val rest = trimmed.removePrefix("dav").trim('/')
            if (rest.isEmpty()) return null
            val slash = rest.indexOf('/')
            return if (slash == -1) {
                DavPath(mount = rest, innerPath = "")
            } else {
                DavPath(mount = rest.substring(0, slash), innerPath = rest.substring(slash + 1))
            }
        }
    }
}
