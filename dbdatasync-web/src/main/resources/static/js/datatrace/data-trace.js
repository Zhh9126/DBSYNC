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
            html += '<tr>'
                + '<td class="text-tertiary" style="font-size:12px;white-space:nowrap;">' + esc(it.time || '-') + '</td>'
                + '<td><span class="badge ' + badge + '">' + esc(label) + '</span></td>'
                + '<td>' + esc(it.operator || '-') + '</td>'
                + '<td style="font-size:12px;">' + esc(it.ref || '-') + '</td>'
                + '<td>' + esc(it.action || '-') + '</td>'
                + '<td>' + esc(it.status || '-') + '</td>'
                + '<td class="text-tertiary" style="font-size:12px;word-break:break-all;">' + esc(it.detail || '-') + '</td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    window.dtQuery = function () {
        var params = {
            keyword: el('dtKeyword') ? el('dtKeyword').value.trim() : '',
            source: el('dtSource') ? el('dtSource').value : '',
            limit: el('dtLimit') ? el('dtLimit').value : '100'
        };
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
        f.elements.limit.value = '300';
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/data-tracking/export';
        f.submit();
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
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', window.dtQuery);
    } else {
        window.dtQuery();
    }
})();
