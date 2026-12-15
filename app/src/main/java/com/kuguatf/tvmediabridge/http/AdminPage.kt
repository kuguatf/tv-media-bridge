package com.kuguatf.tvmediabridge.http

/**
 * `/admin` 管理页（M4）。移动端友好：配置读写 + 凭据状态灯 + 增删行 + 刷新。
 */
object AdminPage {

    data class MountStatus(
        val name: String,
        val kind: String,
        val healthy: Boolean,
        val message: String,
    )

    fun render(
        port: Int,
        password: String,
        sources: List<SourceView>,
        mounts: List<MountView>,
        statuses: List<MountStatus>,
        autoStartOnBoot: Boolean,
        webdavAuthEnabled: Boolean,
        refreshIntervalMinutes: Int,
        lastMessage: String,
        channelCount: Int,
        query: String = "",
    ): String {
        val sourceRows = sources.mapIndexed { i, s ->
            """
            |<div class="entry">
            |  <div class="entry-head">
            |    <button type="button" class="btn-del" onclick="this.closest('.entry').remove()">删除</button>
            |  </div>
            |  <input name="source_name_$i" value="${esc(s.name)}" placeholder="备注名（可选）">
            |  <input name="source_url_$i" value="${esc(s.url)}" placeholder="https://example.com/list.m3u">
            |</div>
            """.trimMargin()
        }.joinToString("\n")

        val mountRows = mounts.mapIndexed { i, m ->
            val st = statuses.firstOrNull { it.name == m.name }
            val dot = if (st == null) "⚪" else if (st.healthy) "🟢" else "🔴"
            val msg = st?.message ?: "未探测"
            val passPlaceholder = if (m.hasPassword) "已设置（留空保持不变）" else "密码"
            val cookiePlaceholder = if (m.hasCookie) "已设置（留空保持不变）" else "夸克整串 Cookie（含 __puus）"
            """
            |<div class="entry mount-entry" data-kind="${m.kind}">
            |  <div class="entry-head">$dot <b>${esc(m.name)}</b> <span class="muted">$msg</span>
            |    <button type="button" class="btn-del" onclick="this.closest('.mount-entry').remove()">删除</button>
            |  </div>
            |  <input name="mount_name_$i" value="${esc(m.name)}" placeholder="挂载点名称">
            |  <select name="mount_kind_$i" onchange="toggleKind(this)">
            |    <option value="webdav" ${if (m.kind == "webdav") "selected" else ""}>WebDAV（坚果云/群晖）</option>
            |    <option value="quark" ${if (m.kind == "quark") "selected" else ""}>夸克网盘</option>
            |  </select>
            |  <div class="webdav-fields">
            |    <input name="mount_url_$i" value="${esc(m.url)}" placeholder="WebDAV URL，如 https://dav.jianguoyun.com/dav/">
            |    <div class="row-2">
            |      <input name="mount_user_$i" value="${esc(m.username)}" placeholder="用户名">
            |      <input name="mount_pass_$i" type="password" placeholder="$passPlaceholder">
            |    </div>
            |  </div>
            |  <div class="quark-fields">
            |    <textarea name="mount_cookie_$i" placeholder="$cookiePlaceholder" rows="3"></textarea>
            |  </div>
            |</div>
            """.trimMargin()
        }.joinToString("\n")

        return """
            |<!doctype html><html lang="zh-CN"><head>
            |<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            |<title>管理 · 电视媒体桥</title>
            |<style>
            |  *{box-sizing:border-box;margin:0;padding:0}
            |  body{font-family:system-ui,-apple-system,"PingFang SC",sans-serif;background:#0d1117;color:#c9d1d9;line-height:1.6;padding:20px;min-height:100vh}
            |  .container{max-width:680px;margin:0 auto}
            |  .header{display:flex;align-items:center;gap:12px;margin-bottom:20px}
            |  .logo{width:36px;height:36px;background:linear-gradient(135deg,#58a6ff,#1f6feb);border-radius:10px;display:flex;align-items:center;justify-content:center;font-size:18px}
            |  h1{font-size:18px;font-weight:600;color:#f0f6fc}
            |  .subtitle{font-size:12px;color:#8b949e}
            |  .badge{margin-left:auto;padding:3px 10px;border-radius:12px;font-size:11px;background:#21262d;color:#8b949e}
            |  .card{background:#161b22;border:1px solid #30363d;border-radius:12px;padding:14px 16px;margin:12px 0}
            |  .card-title{font-size:12px;color:#8b949e;text-transform:uppercase;letter-spacing:0.5px;margin-bottom:12px;font-weight:600}
            |  label{display:block;font-size:12px;color:#8b949e;margin:10px 0 4px}
            |  input,select,textarea{width:100%;padding:10px;background:#0d1117;border:1px solid #30363d;color:#c9d1d9;border-radius:8px;font-size:14px;font-family:inherit}
            |  input:focus,select:focus,textarea:focus{outline:none;border-color:#1f6feb}
            |  .row-2{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-top:8px}
            |  .entry{background:#0d1117;border:1px solid #30363d;border-radius:8px;padding:10px;margin:8px 0}
            |  .entry-head{font-size:13px;margin-bottom:8px}
            |  .entry input{margin-top:6px}
            |  .muted{color:#6e7681;font-size:11px}
            |  .checkbox-row{display:flex;align-items:center;gap:8px;padding:8px 0;font-size:14px;cursor:pointer}
            |  .checkbox-row input{width:auto}
            |  .btn{display:block;width:100%;padding:12px;border-radius:10px;border:none;font-size:15px;font-weight:600;cursor:pointer;margin-top:10px;text-align:center}
            |  .btn-primary{background:#238636;color:#fff}
            |  .btn-primary:hover{background:#2ea043}
            |  .btn-secondary{background:#21262d;color:#c9d1d9;border:1px solid #30363d}
            |  .btn-secondary:hover{background:#30363d}
            |  .btn-add{background:transparent;color:#58a6ff;border:1px dashed #30363d;margin-top:8px;font-size:13px;padding:8px}
            |  .btn-add:hover{border-color:#1f6feb;background:rgba(31,111,235,0.1)}
            |  .btn-del{background:transparent;color:#f85149;border:1px solid #30363d;font-size:11px;padding:2px 8px;border-radius:6px;cursor:pointer;float:right}
            |  .btn-del:hover{border-color:#f85149;background:rgba(248,81,73,0.1)}
            |  .alert-success{background:rgba(35,134,54,0.15);border:1px solid #238636;color:#3fb950;padding:10px 14px;border-radius:8px;margin:10px 0;font-size:13px}
            |  .nav-links{display:flex;gap:10px;flex-wrap:wrap}
            |  .nav-links a{color:#58a6ff;text-decoration:none;font-size:13px;padding:6px 12px;background:#0d1117;border:1px solid #30363d;border-radius:8px}
            |  .nav-links a:hover{border-color:#1f6feb;background:rgba(31,111,235,0.1)}
            |  .empty-hint{color:#6e7681;font-size:12px;padding:8px 0}
            |  .hint{font-size:11px;color:#6e7681;margin-top:6px}
            |  .quark-fields{display:none}
            |  .mount-entry[data-kind="quark"] .webdav-fields{display:none}
            |  .mount-entry[data-kind="quark"] .quark-fields{display:block}
            |</style></head><body>
            |<div class="container">
            |  <div class="header">
            |    <div class="logo">⚙️</div>
            |    <div>
            |      <h1>管理面板</h1>
            |      <div class="subtitle">运行中 · 端口 $port · $channelCount 个频道</div>
            |    </div>
            |    <span class="badge">${esc(lastMessage)}</span>
            |  </div>
            |${if (query.contains("saved=1")) "\n            |  <div class=\"alert-success\">✅ 配置已保存</div>" else ""}
            |${if (query.contains("refreshed=1")) "\n            |  <div class=\"alert-success\">✅ 已刷新</div>" else ""}
            |
            |  <div class="card">
            |    <div class="card-title">快速导航</div>
            |    <div class="nav-links">
            |      <a href="/playlist/all.m3u" target="_blank">📺 播放清单 (m3u)</a>
            |      <a href="/" target="_blank">📊 状态页</a>
            |      <a href="/epg.xml" target="_blank">📅 节目单 (EPG)</a>
            |    </div>
            |  </div>
            |
            |  <form method="get" action="/admin/api/config">
            |    <div class="card">
            |      <div class="card-title">基础设置</div>
            |      <div class="row-2">
            |        <div><label>端口</label><input name="port" value="$port"></div>
            |        <div><label>管理密码</label><input name="password" type="password" placeholder="留空保持不变"></div>
            |      </div>
            |      <label>刷新间隔（分钟）</label>
            |      <input name="refreshIntervalMinutes" value="$refreshIntervalMinutes">
            |      <label class="checkbox-row"><input type="checkbox" name="autoStartOnBoot" ${if (autoStartOnBoot) "checked" else ""}> 开机自启</label>
            |      <label class="checkbox-row"><input type="checkbox" name="webdavAuthEnabled" ${if (webdavAuthEnabled) "checked" else ""}> WebDAV 需要认证（关闭后 Kodi 免密）</label>
            |    </div>
            |
            |    <div class="card" id="sources-card">
            |      <div class="card-title">订阅源（m3u 地址）</div>
            |      ${if (sources.isEmpty()) "<div class=\"empty-hint\">暂无订阅源。内置 63 个央视频道已自动启用，可在此追加外部 m3u 源。</div>" else ""}
            |      $sourceRows
            |      <button type="button" class="btn btn-add" onclick="addSource()">+ 添加订阅源</button>
            |    </div>
            |
            |    <div class="card" id="mounts-card">
            |      <div class="card-title">网盘挂载点</div>
            |      ${if (mounts.isEmpty()) "<div class=\"empty-hint\">暂无挂载点。可挂载 WebDAV（坚果云/群晖）或夸克网盘，实现云盘媒体库浏览。</div>" else ""}
            |      $mountRows
            |      <button type="button" class="btn btn-add" onclick="addMount()">+ 添加挂载点</button>
            |      <div class="hint">状态灯：🟢 已配置 · 🔴 Cookie/密码失效 · ⚪ 未探测</div>
            |    </div>
            |
            |    <button type="submit" class="btn btn-primary">💾 保存配置</button>
            |  </form>
            |
            |  <form method="get" action="/admin/refresh">
            |    <button type="submit" class="btn btn-secondary">🔄 立即刷新清单</button>
            |  </form>
            |</div>
            |
            |<script>
            |let sourceIdx = ${sources.size};
            |let mountIdx = ${mounts.size};
            |
            |function addSource(){
            |  const div = document.createElement('div');
            |  div.className = 'entry';
            |  div.innerHTML = '<div class="entry-head"><button type="button" class="btn-del" onclick="this.closest(\'.entry\').remove()">删除</button></div>' +
            |    '<input name="source_name_'+sourceIdx+'" placeholder="备注名（可选）">' +
            |    '<input name="source_url_'+sourceIdx+'" placeholder="https://example.com/list.m3u">';
            |  document.getElementById('sources-card').appendChild(div);
            |  sourceIdx++;
            |}
            |function addMount(){
            |  const div = document.createElement('div');
            |  div.className = 'entry mount-entry';
            |  div.dataset.kind = 'webdav';
            |  div.innerHTML =
            |    '<div class="entry-head">🆕 新挂载点 <span class="muted">未配置</span>' +
            |    '  <button type="button" class="btn-del" onclick="this.closest(\'.mount-entry\').remove()">删除</button>' +
            |    '</div>' +
            |    '<input name="mount_name_'+mountIdx+'" placeholder="挂载点名称">' +
            |    '<select name="mount_kind_'+mountIdx+'" onchange="toggleKind(this)">' +
            |    '  <option value="webdav">WebDAV（坚果云/群晖）</option>' +
            |    '  <option value="quark">夸克网盘</option>' +
            |    '</select>' +
            |    '<div class="webdav-fields">' +
            |    '  <input name="mount_url_'+mountIdx+'" placeholder="WebDAV URL">' +
            |    '  <div class="row-2">' +
            |    '    <input name="mount_user_'+mountIdx+'" placeholder="用户名">' +
            |    '    <input name="mount_pass_'+mountIdx+'" type="password" placeholder="密码">' +
            |    '  </div>' +
            |    '</div>' +
            |    '<div class="quark-fields">' +
            |    '  <textarea name="mount_cookie_'+mountIdx+'" placeholder="夸克整串 Cookie" rows="3"></textarea>' +
            |    '</div>';
            |  document.getElementById('mounts-card').appendChild(div);
            |  mountIdx++;
            |}
            |function toggleKind(sel){
            |  const entry = sel.closest('.mount-entry');
            |  entry.dataset.kind = sel.value;
            |}
            |</script>
            |</body></html>
        """.trimMargin()
    }

    data class SourceView(val url: String, val name: String)

    data class MountView(
        val name: String,
        val kind: String,
        val url: String,
        val username: String,
        /** 是否已配置密码（用于占位提示）。 */
        val hasPassword: Boolean,
        /** 是否已配置 Cookie（用于占位提示）。 */
        val hasCookie: Boolean,
    )

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
