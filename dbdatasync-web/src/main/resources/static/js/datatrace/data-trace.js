/*
 * DBDataSync · 数据追踪（Wave62；Wave63-A CSV 导出）
 * 关键词 + 来源聚合数据变更时间线（SQL 工单 / 回滚执行 / ETL 运行）：dtQuery / dtExport，复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        if (typeof escapeHtml === 'function') {
            return escapeHtml(s);
        }
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    var SOURCE_LABEL = { TICKET: 'SQL 工单', ROLLBACK: '回滚执行', ETL: 'ETL 运行' };
    var SOURCE_BADGE = { TICKET: 'badge-warning', ROLLBACK: 'badge-error', ETL: 'badge-info' };

    function render(data) {
        var body = el('dtBody');
        var summary = el('dtSummary');
        var items = (data && data.items) || [];
        var sources = (data && data.sources) || {};
        var total = data && data.total != null ? data.total : 0;
        var text = '共 ' + total + ' 条 · SQL 工单 ' + (sources.TICKET || 0)
            + ' / 回滚执行 ' + (sources.ROLLBACK || 0)
            + ' / ETL 运行 ' + (sources.ETL || 0);
        if (total > items.length) {
            text += '（显示前 ' + items.length + ' 条）';
        }
        if (summary) {
            summary.textContent = text;
        }
        if (!body) {
            return;
        }
        if (!items.length) {
            body.innerHTML = '<tr><td colspan="7" class="list-placeholder-cell">暂无匹配的数据变更记录（可输入表名 / 工单号 / 管道名试试）</td></tr>';
            return;
        }
        var html = '';
        items.forEach(function (it) {
            var key = String(it.source || '').toUpperCase();
            var badge = SOURCE_BADGE[key] || 'badge-outline';
            var label = SOURCE_LABEL[key] || (it.source || '-');
            var ref = it.ref || '';
            // Wave64-A / Wave68：对象关联跳转（工单/回滚 → SQL 工单页并预填关键词查询；ETL → ETL 管道页）
            var refHtml = esc(ref || '-');
            if (ref && (key === 'TICKET' || key === 'ROLLBACK')) {
                refHtml = '<a href="javascript:void(0)" data-ref="' + esc(ref) + '" '
                    + 'onclick="window.dtJump(\'SQL_TICKET\', this.getAttribute(\'data-ref\'))" '
                    + 'style="color:#2563eb;text-decoration:underline;" title="跳转到 SQL 工单并预填关键词（对象：'
                    + esc(ref) + '）">' + esc(ref) + '</a>';
            } else if (ref && key === 'ETL') {
                refHtml = '<a href="javascript:void(0)" data-ref="' + esc(ref) + '" '
                    + 'onclick="window.dtJump(\'ETL_PIPELINE\', this.getAttribute(\'data-ref\'))" '
                    + 'style="color:#2563eb;text-decoration:underline;" title="跳转到 ETL 管道列表（管道/运行：'
                    + esc(ref) + '）">' + esc(ref) + '</a>';
            }
            html += '<tr>'
                + '<td class="text-tertiary" style="font-size:12px;white-space:nowrap;">' + esc(it.time || '-') + '</td>'
                + '<td><span class="badge ' + badge + '">' + esc(label) + '</span></td>'
                + '<td>' + esc(it.operator || '-') + '</td>'
                + '<td style="font-size:12px;">' + refHtml + '</td>'
                + '<td>' + esc(it.action || '-') + '</td>'
                + '<td>' + esc(it.status || '-') + '</td>'
                + '<td class="text-tertiary" style="font-size:12px;word-break:break-all;">' + esc(it.detail || '-') + '</td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    /* Wave64-A / Wave68 / Wave70：事件对象关联跳转
     * - 工单/回滚 → /sql-ticket 并预填 #ticketKeyword 触发查询；
     * - ETL → /etl-pipeline 并在管道列表中定位（data-id 或名称包含 ref）后点击选中查看运行历史。 */
    window.dtJump = function (type, ref) {
        var isEtl = type === 'ETL_PIPELINE';
        var url = isEtl ? '/etl-pipeline' : '/sql-ticket';
        var keyword = String(ref == null ? '' : ref).trim();
        try {
            if (typeof doLoader === 'function') {
                doLoader(url);
            } else {
                window.location.href = url;
                return;
            }
        } catch (e) {
            window.location.href = url;
            return;
        }
        if (!keyword) {
            return;
        }
        if (isEtl) {
            // Wave70：等待 ETL 管道列表加载，按 data-id 优先、名称文本其次定位管道并点击选中（最多约 2 秒）
            var lower = keyword.toLowerCase();
            var etlTries = 0;
            var etlTimer = setInterval(function () {
                etlTries++;
                var items = document.querySelectorAll('#etlList .etl-list-item');
                if (items && items.length) {
                    var hit = null;
                    for (var i = 0; i < items.length; i++) {
                        var id = String(items[i].getAttribute('data-id') || '').toLowerCase();
                        var text = String(items[i].textContent || '').toLowerCase();
                        if (id === lower || text.indexOf(lower) >= 0) {
                            hit = items[i];
                            break;
                        }
                    }
                    if (hit) {
                        clearInterval(etlTimer);
                        try {
                            hit.click();
                        } catch (e) {
                            // 忽略
                        }
                        return;
                    }
                }
                if (etlTries >= 40) {
                    clearInterval(etlTimer);
                }
            }, 50);
            return;
        }
        // Wave68：等待 SQL 工单页片段加载完成，把对象号填入关键词搜索框并触发查询（最多约 2 秒）
        var tries = 0;
        var timer = setInterval(function () {
            tries++;
            var input = document.getElementById('ticketKeyword');
            if (input) {
                clearInterval(timer);
                input.value = keyword;
                if (typeof window.sqlTicketLoad === 'function') {
                    window.sqlTicketLoad();
                } else {
                    try {
                        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', keyCode: 13, bubbles: true }));
                    } catch (e) {
                        // 忽略
                    }
                }
            } else if (tries >= 40) {
                clearInterval(timer);
            }
        }, 50);
    };

    window.dtQuery = function () {
        var params = {
            keyword: el('dtKeyword') ? el('dtKeyword').value.trim() : '',
            source: el('dtSource') ? el('dtSource').value : '',
            order: el('dtOrder') ? el('dtOrder').value : '',
            limit: el('dtLimit') ? el('dtLimit').value : '100'
        };
        saveOrder();
        saveFilter();
        doPoster('/data-tracking/trace', params, function (res) {
            if (res && res.success) {
                render(res.data || {});
            } else {
                render({ items: [] });
                if (typeof bootGrowl === 'function' && res && res.message) {
                    bootGrowl(res.message, 'danger');
                }
            }
        });
    };

    /* Wave63-A：按当前筛选条件导出数据追踪 CSV（隐藏表单 POST，文件下载；上限 300 条） */
    window.dtExport = function () {
        var f = el('dtExportForm');
        if (!f) {
            return;
        }
        f.elements.keyword.value = el('dtKeyword') ? el('dtKeyword').value.trim() : '';
        f.elements.source.value = el('dtSource') ? el('dtSource').value : '';
        if (f.elements.order) {
            f.elements.order.value = el('dtOrder') ? el('dtOrder').value : '';
        }
        f.elements.limit.value = '300';
        saveOrder();
        saveFilter();
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/data-tracking/export';
        f.submit();
    };

    /* Wave73：排序偏好记忆（localStorage dbsync_dt_order，刷新/重进页面保持上次排序） */
    function applySavedOrder() {
        try {
            var saved = window.localStorage ? window.localStorage.getItem('dbsync_dt_order') : null;
            if (saved === 'asc' || saved === 'desc') {
                var sel = el('dtOrder');
                if (sel) {
                    sel.value = saved;
                }
            }
        } catch (e) {
            // 忽略隐私模式等异常
        }
    }

    function saveOrder() {
        try {
            var sel = el('dtOrder');
            if (sel && window.localStorage) {
                window.localStorage.setItem('dbsync_dt_order', sel.value);
            }
        } catch (e) {
            // 忽略
        }
    }

    /* Wave75：筛选条件记忆（localStorage dbsync_dt_filter，刷新/重进页面恢复关键词 / 来源 / 最大条数） */
    var FILTER_KEY = 'dbsync_dt_filter';
    var VALID_SOURCES = ['', 'TICKET', 'ROLLBACK', 'ETL'];

    function applySavedFilter() {
        try {
            var raw = window.localStorage ? window.localStorage.getItem(FILTER_KEY) : null;
            if (!raw) {
                return;
            }
            var saved = JSON.parse(raw);
            if (!saved || typeof saved !== 'object') {
                return;
            }
            var kw = el('dtKeyword');
            if (kw && typeof saved.keyword === 'string') {
                kw.value = saved.keyword.substring(0, 200);
            }
            var src = el('dtSource');
            if (src && typeof saved.source === 'string' && VALID_SOURCES.indexOf(saved.source) >= 0) {
                src.value = saved.source;
            }
            var lim = el('dtLimit');
            if (lim && saved.limit != null && saved.limit !== '') {
                var n = parseInt(saved.limit, 10);
                if (!isNaN(n) && n >= 1 && n <= 300) {
                    lim.value = String(n);
                }
            }
        } catch (e) {
            // 忽略隐私模式 / JSON 损坏等异常
        }
    }

    function saveFilter() {
        try {
            if (!window.localStorage) {
                return;
            }
            var data = {
                keyword: el('dtKeyword') ? el('dtKeyword').value.trim() : '',
                source: el('dtSource') ? el('dtSource').value : '',
                limit: el('dtLimit') ? el('dtLimit').value : ''
            };
            window.localStorage.setItem(FILTER_KEY, JSON.stringify(data));
        } catch (e) {
            // 忽略
        }
    }

    /* Wave77：快捷筛选收藏（localStorage dbsync_dt_favorites，最多 10 个，名称 ≤30 字；只存关键词 / 来源） */
    var FAV_KEY = 'dbsync_dt_favorites';
    var MAX_FAVORITES = 10;

    function sourceLabelOf(code) {
        if (code === 'TICKET') { return 'SQL 工单'; }
        if (code === 'ROLLBACK') { return '回滚执行'; }
        if (code === 'ETL') { return 'ETL 运行'; }
        return code;
    }

    function loadFavorites() {
        try {
            var raw = window.localStorage ? window.localStorage.getItem(FAV_KEY) : null;
            if (!raw) {
                return [];
            }
            var list = JSON.parse(raw);
            if (!list || !Array.isArray(list)) {
                return [];
            }
            return list.filter(function (f) {
                return f && typeof f === 'object' && typeof f.name === 'string';
            }).slice(0, MAX_FAVORITES);
        } catch (e) {
            return [];
        }
    }

    function storeFavorites(list) {
        try {
            if (window.localStorage) {
                window.localStorage.setItem(FAV_KEY, JSON.stringify(list));
            }
        } catch (e) {
            // 忽略
        }
    }

    function renderFavorites() {
        var sel = el('dtFavSelect');
        if (!sel) {
            return;
        }
        var list = loadFavorites();
        var html = '<option value="">未保存筛选</option>';
        list.forEach(function (f, i) {
            var desc = (f.keyword ? f.keyword : '全部') + ' · ' + (f.source ? sourceLabelOf(f.source) : '全部来源');
            html += '<option value="' + i + '">' + esc(f.name) + '（' + esc(desc) + '）</option>';
        });
        sel.innerHTML = html;
    }

    window.dtSaveFavorite = function () {
        var keyword = el('dtKeyword') ? el('dtKeyword').value.trim() : '';
        var source = el('dtSource') ? el('dtSource').value : '';
        if (!keyword && !source) {
            if (typeof bootGrowl === 'function') {
                bootGrowl('请先填写关键词或选择来源再保存收藏', 'danger');
            }
            return;
        }
        var name = null;
        if (typeof window.prompt === 'function') {
            name = window.prompt('收藏名称（最多 30 字）：', keyword || sourceLabelOf(source) || '筛选');
        }
        if (name === null) {
            return;
        }
        name = String(name).trim().substring(0, 30);
        if (!name) {
            if (typeof bootGrowl === 'function') {
                bootGrowl('收藏名称不能为空', 'danger');
            }
            return;
        }
        var list = loadFavorites();
        if (list.length >= MAX_FAVORITES) {
            if (typeof bootGrowl === 'function') {
                bootGrowl('最多保存 ' + MAX_FAVORITES + ' 个快捷筛选，请先删除一些', 'danger');
            }
            return;
        }
        list.push({ name: name, keyword: keyword, source: source });
        storeFavorites(list);
        renderFavorites();
        var sel = el('dtFavSelect');
        if (sel) {
            sel.value = String(list.length - 1);
        }
        if (typeof bootGrowl === 'function') {
            bootGrowl('已保存快捷筛选：' + name, 'success');
        }
    };

    window.dtApplyFavorite = function () {
        var sel = el('dtFavSelect');
        if (!sel || sel.value === '') {
            return;
        }
        var f = loadFavorites()[parseInt(sel.value, 10)];
        if (!f) {
            return;
        }
        var kw = el('dtKeyword');
        if (kw) {
            kw.value = typeof f.keyword === 'string' ? f.keyword : '';
        }
        var src = el('dtSource');
        if (src && typeof f.source === 'string' && VALID_SOURCES.indexOf(f.source) >= 0) {
            src.value = f.source;
        }
        window.dtQuery();
    };

    window.dtDeleteFavorite = function () {
        var sel = el('dtFavSelect');
        if (!sel || sel.value === '') {
            if (typeof bootGrowl === 'function') {
                bootGrowl('请先在下拉中选择要删除的收藏', 'danger');
            }
            return;
        }
        var idx = parseInt(sel.value, 10);
        var list = loadFavorites();
        var f = list[idx];
        if (!f) {
            return;
        }
        if (typeof window.confirm === 'function' && !window.confirm('删除快捷筛选「' + f.name + '」？')) {
            return;
        }
        list.splice(idx, 1);
        storeFavorites(list);
        renderFavorites();
        if (typeof bootGrowl === 'function') {
            bootGrowl('已删除快捷筛选：' + f.name, 'success');
        }
    };

    var input = el('dtKeyword');
    if (input) {
        input.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                window.dtQuery();
            }
        });
    }
    function initTrace() {
        applySavedOrder();
        applySavedFilter();
        renderFavorites();
        var orderSel = el('dtOrder');
        if (orderSel) {
            orderSel.addEventListener('change', saveOrder);
        }
        window.dtQuery();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', initTrace);
    } else {
        initTrace();
    }
})();
