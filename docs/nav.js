/* Shared sidebar navigation for the technical documents under docs/.
   Injected by one script tag per page; embedded figures skip it so a host page doesn't grow a nav inside itself. */
(function () {
  "use strict";
  if (window.self !== window.top) return;

  var script = document.currentScript;
  var here = script && script.src ? script.src : location.href;
  var base = here.substring(0, here.lastIndexOf("/") + 1);

    var groups = [
    { title: "总览", items: [
      { href: "index.html", label: "方案索引" }
    ] },
    { title: "产品思考", items: [
      { href: "prd/model-above.html", label: "模型之上" },
      { href: "prd/superagent-product-thinking.html", label: "产品思考" }
    ] },
    { title: "整体架构", items: [
      { href: "prd/superagent-architecture.html", label: "总体架构" },
      { href: "prd/superagent-cluster.html", label: "集群化架构" },
      { href: "prd/architecture-diagram-zh.html", label: "架构图（中）" },
      { href: "prd/architecture-diagram-en.html", label: "架构图（英）" }
    ] },
    { title: "平台与任务", items: [
      { href: "superagent-tenancy.html", label: "多租户与权限" },
      { href: "superagent-company-mcp.html", label: "公司内置 MCP" },
      { href: "superagent-permission.html", label: "权限体系模块" },
      { href: "superagent-project.html", label: "项目实现方案" },
      { href: "superagent-plugins.html", label: "任务插件化与工作类型" },
      { href: "superagent-rsi.html", label: "工作类型自我改进（RSI）" },
      { href: "superagent-requirements.html", label: "需求空间" },
      { href: "superagent-knowledge.html", label: "文件存储与知识库" },
      { href: "superagent-memory.html", label: "Agent 记忆" },
      { href: "model-routing.html", label: "模型选择与路由" },
      { href: "superagent-model-evaluation.html", label: "模型评测" },
      { href: "superagent-cost.html", label: "成本优化" },
      { href: "superagent-observability.html", label: "可观测体系" },
      { href: "superagent-analytics.html", label: "大盘与分析" }
    ] },
    { title: "执行与隔离", items: [
      { href: "superagent-worker-router.html", label: "Worker 与路由" },
      { href: "superagent-runtime-isolation.html", label: "运行时隔离" },
      { href: "superagent-agent-security.html", label: "Agent 执行安全" },
      { href: "superagent-model-gateway.html", label: "内部模型网关" }
    ] },
    { title: "渠道、事件与推进", items: [
      { href: "superagent-channels.html", label: "消息渠道与对外连接" },
      { href: "superagent-event-pipeline.html", label: "事件分拣与任务沉淀" },
      { href: "superagent-advancement.html", label: "自主推进" },
      { href: "superagent-alerts.html", label: "告警与通知" }
    ] },
    { title: "其他", items: [
      { href: "superagent-configuration.html", label: "配置说明" },
      { href: "superagent-connectors.html", label: "连接器" },
      { href: "prd/general-task-detail-mock.html", label: "普通任务详情原型" },
      { href: "prd/org-architecture-mock.html", label: "组织架构原型" },
      { href: "prd/subtitle-task-detail-mock.html", label: "字幕任务详情原型" },
      { href: "oryxwork-logo.html", label: "Logo" },
      { href: "oryxwork-mascot.html", label: "吉祥物" }
    ] }
  ];

  var css = [
    "#docs-nav{position:fixed;top:0;left:0;bottom:0;width:232px;z-index:2147483000;overflow-y:auto;",
    "background:#fff;border-right:1px solid #e5e7eb;padding:14px 10px 28px;",
    "font:13px/1.5 -apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Hiragino Sans GB','Microsoft YaHei',sans-serif;",
    "color:#3f4450;display:none}",
    "html.docs-nav-open #docs-nav{display:block}",
    "html.docs-nav-open body{padding-left:232px}",
    "#docs-nav .nav-title{font-size:14px;font-weight:600;color:#14171d;padding:0 8px 4px;display:flex;align-items:center;justify-content:space-between;gap:8px}",
    "#docs-nav .nav-collapse{border:0;background:none;color:#8b93a1;font:inherit;cursor:pointer;padding:2px 4px}",
    "#docs-nav a{display:block;padding:4px 8px;border-radius:6px;color:#3f4450;text-decoration:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}",
    "#docs-nav a:hover{background:#f2f3f5}",
    "#docs-nav a.is-current{background:#eef2ff;color:#2457f5;font-weight:600}",
    "#docs-nav .nav-group{margin-top:14px;padding:0 8px 3px;font-size:11px;letter-spacing:.06em;color:#9aa1ad}",
    "#docs-nav-open{position:fixed;top:10px;left:10px;z-index:2147483001;display:none;width:34px;height:34px;",
    "border:1px solid #e5e7eb;border-radius:8px;background:#fff;color:#3f4450;font:16px/1 sans-serif;cursor:pointer}",
    "html:not(.docs-nav-open) #docs-nav-open{display:block}",
    "@media (max-width:900px){html.docs-nav-open body{padding-left:0}#docs-nav{width:78vw;max-width:300px;box-shadow:0 12px 40px rgba(0,0,0,.2)}}",
    "@media print{#docs-nav,#docs-nav-open{display:none!important}html.docs-nav-open body{padding-left:0!important}}",
    "@media (prefers-color-scheme:dark){:root:not([data-theme=\"light\"]) #docs-nav{background:#171a20;border-color:#2a2f38;color:#c8ccd4}",
    ":root:not([data-theme=\"light\"]) #docs-nav .nav-title{color:#e7e9ee}",
    ":root:not([data-theme=\"light\"]) #docs-nav a{color:#c8ccd4}",
    ":root:not([data-theme=\"light\"]) #docs-nav a:hover{background:#22262e}",
    ":root:not([data-theme=\"light\"]) #docs-nav a.is-current{background:#1b2440;color:#a9bcff}",
    ":root:not([data-theme=\"light\"]) #docs-nav .nav-group{color:#8b93a1}",
    ":root:not([data-theme=\"light\"]) #docs-nav-open{background:#171a20;border-color:#2a2f38;color:#c8ccd4}}",
    ":root[data-theme=\"dark\"] #docs-nav{background:#171a20;border-color:#2a2f38;color:#c8ccd4}",
    ":root[data-theme=\"dark\"] #docs-nav .nav-title{color:#e7e9ee}",
    ":root[data-theme=\"dark\"] #docs-nav a{color:#c8ccd4}",
    ":root[data-theme=\"dark\"] #docs-nav a:hover{background:#22262e}",
    ":root[data-theme=\"dark\"] #docs-nav a.is-current{background:#1b2440;color:#a9bcff}",
    ":root[data-theme=\"dark\"] #docs-nav .nav-group{color:#8b93a1}",
    ":root[data-theme=\"dark\"] #docs-nav-open{background:#171a20;border-color:#2a2f38;color:#c8ccd4}"
  ].join("\n");

  var style = document.createElement("style");
  style.textContent = css;
  document.head.appendChild(style);

  var nav = document.createElement("nav");
  nav.id = "docs-nav";
  nav.setAttribute("aria-label", "技术文档");

  var title = document.createElement("div");
  title.className = "nav-title";
  title.appendChild(document.createTextNode("OryxWork 技术方案"));
  var collapse = document.createElement("button");
  collapse.type = "button";
  collapse.className = "nav-collapse";
  collapse.textContent = "‹";
  collapse.setAttribute("aria-label", "收起导航");
  collapse.addEventListener("click", function () { setOpen(false); });
  title.appendChild(collapse);
  nav.appendChild(title);

  var currentPath = location.pathname;
  groups.forEach(function (group) {
    var head = document.createElement("div");
    head.className = "nav-group";
    head.textContent = group.title;
    nav.appendChild(head);
    group.items.forEach(function (item) {
      var a = document.createElement("a");
      a.href = base + item.href;
      a.textContent = item.label;
      a.title = item.label;
      try {
        if (new URL(a.href).pathname === currentPath) {
          a.className = "is-current";
          a.setAttribute("aria-current", "page");
        }
      } catch (e) { /* keep the link */ }
      nav.appendChild(a);
    });
  });

  var opener = document.createElement("button");
  opener.type = "button";
  opener.id = "docs-nav-open";
  opener.textContent = "☰";
  opener.setAttribute("aria-label", "打开导航");
  opener.addEventListener("click", function () { setOpen(true); });

  function setOpen(open) {
    document.documentElement.classList.toggle("docs-nav-open", open);
    try { localStorage.setItem("docs-nav-open", open ? "1" : "0"); } catch (e) { /* private mode */ }
  }

  var stored = null;
  try { stored = localStorage.getItem("docs-nav-open"); } catch (e) { stored = null; }
  var wide = window.matchMedia("(min-width: 901px)").matches;
  var hasOwnSidebar = !!document.querySelector(".side, aside.side, .app-side, #sidebar");
  setOpen(stored === null ? (wide && !hasOwnSidebar) : stored === "1");

  document.body.insertBefore(opener, document.body.firstChild);
  document.body.insertBefore(nav, document.body.firstChild);
})();
