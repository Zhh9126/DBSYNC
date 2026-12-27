/*
 * DBDataSync · SQL 优化建议（Wave39-C / Wave42-C）
 * 依赖全局 doPoster（framework.js）与 bootGrowl；动态内容均做 HTML 转义。
 * 暴露 window.soRun（规则审查）与 window.soExplain（EXPLAIN 执行计划），页面加载后不自动执行分析。
 */
(function () {
    'use strict';

    var EXPLAIN_MAX_ROWS = 50;

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    var LEVEL_BADGE = { CRITICAL: 'badge-error', WARN: 'badge-warning', INFO: 'badge-info' };
    var LEVEL_LABEL = { CRITICAL: '严重', WARN: '警告', INFO: '提示' };

    function toast(message, type) {
        if (typeof window.bootGrowl === 'function') {
            window.bootGrowl(message, type || 'warning');
        }
    }

    function renderSummary(data) {
        var s = data.summary || {};
        var html = '<span class="badge badge-info">建议总计 ' + esc(s.total != null ? s.total : 0) + '</span> '
            + '<span class="badge badge-error">严重 ' + esc(s.critical != null ? s.critical : 0) + '</span> '
            + '<span class="badge badge-warning">警告 ' + esc(s.warn != null ? s.warn : 0) + '</span> '
            + '<span class="badge badge-info">提示 ' + esc(s.info != null ? s.info : 0) + '</span>'
            + '<span class="panel-sub" style="margin-left:8px;">' + esc(s.sqlType || 'unknown')
            + ' · ' + esc(data.analyzedAt || '--') + '</span>';
        el('soSummary').innerHTML = html;
    }

    function renderItem(item) {
        var level = String(item.level || 'INFO').toUpperCase();
        var badge = LEVEL_BADGE[level] || 'badge-info';
        var label = LEVEL_LABEL[level] || level;
        var html = '<div class="so-tip-item" style="border:1px solid rgba(128,128,128,.25);border-radius:8px;padding:10px 12px;margin-bottom:10px;">'
            + '<div><span class="badge ' + badge + '">' + esc(label) + '</span> '
            + '<strong>' + esc(item.title || '') + '</strong> '
            + '<span class="panel-sub">' + esc(item.rule || '') + '</span></div>'
            + '<div style="margin-top:4px;line-height:1.5;">' + esc(item.detail || '') + '</div>';
        if (item.suggestion) {
            html += '<pre class="ticket-sql" style="margin:6px 0 0;">' + esc(item.suggestion) + '</pre>';
        }
        return html + '</div>';
    }

    function renderList(suggestions) {
        var box = el('soList');
        if (!suggestions || !suggestions.length) {
            box.innerHTML = '<div class="list-placeholder">未发现明显优化点</div>';
            return;
        }
        var html = '';
        for (var i = 0; i < suggestions.length; i++) {
            html += renderItem(suggestions[i] || {});
        }
        box.innerHTML = html;
    }

    function renderExplainSummary(data) {
        var hints = data.hints || [];
        var warn = 0;
        var info = 0;
        for (var i = 0; i < hints.length; i++) {
            var level = String((hints[i] || {}).level || 'INFO').toUpperCase();
            if (level === 'WARN') { warn++; } else if (level === 'INFO' || level === 'CRITICAL') { info++; }
        }
        var rows = data.rows || [];
        var html = '<span class="badge badge-info">执行计划 ' + esc(rows.length) + ' 行</span> '
            + '<span class="badge badge-warning">警告 ' + esc(warn) + '</span> '
            + '<span class="badge badge-info">提示 ' + esc(info) + '</span>'
            + '<span class="panel-sub" style="margin-left:8px;">' + esc(data.sqlType || 'select')
            + ' · ' + esc(data.analyzedAt || '--') + '</span>';
        el('soSummary').innerHTML = html;
    }

    function renderExplainHint(item) {
        var level = String(item.level || 'INFO').toUpperCase();
        var badge = LEVEL_BADGE[level] || 'badge-info';
        var label = LEVEL_LABEL[level] || level;
        return '<div class="so-tip-item" style="border:1px solid rgba(128,128,128,.25);border-radius:8px;padding:10px 12px;margin-bottom:10px;">'
            + '<div><span class="badge ' + badge + '">' + esc(label) + '</span> '
            + '<strong>' + esc(item.title || '') + '</strong></div>'
            + '<div style="margin-top:4px;line-height:1.5;">' + esc(item.detail || '') + '</div></div>';
    }

    function renderExplainPlan(data) {
        var box = el('soList');
        var hints = data.hints || [];
        var columns = data.columns || [];
        var rows = data.rows || [];
        if (!columns.length && !hints.length) {
            box.innerHTML = '<div class="list-placeholder">执行计划为空</div>';
            return;
        }
        var html = '';
        for (var i = 0; i < hints.length; i++) {
            html += renderExplainHint(hints[i] || {});
        }
        if (columns.length) {
            var shown = rows.length > EXPLAIN_MAX_ROWS ? rows.slice(0, EXPLAIN_MAX_ROWS) : rows;
            html += '<div style="overflow:auto;max-height:360px;"><table class="table" style="margin-top:4px;"><thead><tr>';
            for (var c = 0; c < columns.length; c++) {
                html += '<th>' + esc(columns[c]) + '</th>';
            }
            html += '</tr></thead><tbody>';
            for (var r = 0; r < shown.length; r++) {
                html += '<tr>';
                var row = shown[r] || {};
                for (var k = 0; k < columns.length; k++) {
                    html += '<td>' + esc(row[columns[k]]) + '</td>';
                }
                html += '</tr>';
            }
            html += '</tbody></table></div>';
            if (rows.length > EXPLAIN_MAX_ROWS) {
                html += '<div class="panel-sub" style="margin-top:4px;">执行计划共 ' + esc(rows.length)
                    + ' 行，仅展示前 ' + EXPLAIN_MAX_ROWS + ' 行</div>';
            }
        }
        box.innerHTML = html;
    }

    window.soRun = function () {
        var box = el('soSql');
        var sql = box ? box.value : '';
        if (!sql || !sql.trim()) {
            toast('请输入待分析的 SQL', 'warning');
            return;
        }
        doPoster('/sql-optimize/suggest', { sql: sql }, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                renderSummary(data);
                renderList(data.suggestions || []);
            } else {
                toast((res && res.message) || 'SQL 分析失败', 'danger');
            }
        });
    };

    window.soExplain = function () {
        var box = el('soSql');
        var sql = box ? box.value : '';
        if (!sql || !sql.trim()) {
            toast('请输入待分析的 SQL', 'warning');
            return;
        }
        var connBox = el('soConnector');
        var connectorId = connBox ? connBox.value : '';
        doPoster('/sql-optimize/explain', { connectorId: connectorId, sql: sql }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '执行计划分析失败', 'danger');
                return;
            }
            var data = res.data || {};
            if (data.executed === false) {
                toast(data.error || '执行计划获取失败', 'warning');
                return;
            }
            renderExplainSummary(data);
            renderExplainPlan(data);
        });
    };

    try {
        var prefill = sessionStorage.getItem('sql-optimize.prefill');
        if (prefill) {
            sessionStorage.removeItem('sql-optimize.prefill');
            var ta = el('soSql');
            if (ta && !ta.value.trim()) { ta.value = prefill; }
        }
    } catch (e) { /* ignore */ }
})();
