/*
 * DBDataSync · 差异修复（Wave44-C）
 * 依赖全局 doPoster（framework.js）与 bootGrowl；动态内容均做 HTML 转义。
 * 暴露 window.cfBuild（生成修复 SQL 预览）与 window.cfCopyAll（拼接分号一键复制）。
 */
(function () {
    'use strict';

    var lastSqls = [];

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function toast(message, type) {
        if (typeof window.bootGrowl === 'function') {
            window.bootGrowl(message, type || 'warning');
        }
    }

    function sqlType(sql) {
        if (!sql) {
            return 'SKIP';
        }
        var s = String(sql).toUpperCase();
        if (s.indexOf('UPDATE') === 0) { return 'UPDATE'; }
        if (s.indexOf('INSERT') === 0) { return 'INSERT'; }
        if (s.indexOf('DELETE') === 0) { return 'DELETE'; }
        return 'OTHER';
    }

    var TYPE_BADGE = { UPDATE: 'badge-warning', INSERT: 'badge-info', DELETE: 'badge-error' };

    function renderSummary(data) {
        var items = data.items || [];
        var counts = { UPDATE: 0, INSERT: 0, DELETE: 0, SKIP: 0, OTHER: 0 };
        for (var i = 0; i < items.length; i++) {
            counts[sqlType((items[i] || {}).sql)]++;
        }
        var html = '<span class="badge badge-info">语句总计 ' + esc(items.length) + '</span> '
            + '<span class="badge badge-warning">UPDATE ' + esc(counts.UPDATE) + '</span> '
            + '<span class="badge badge-info">INSERT ' + esc(counts.INSERT) + '</span> '
            + '<span class="badge badge-error">DELETE ' + esc(counts.DELETE) + '</span> '
            + '<span class="panel-sub">未生成 ' + esc(counts.SKIP + counts.OTHER)
            + ' 条 · 生成时间 ' + esc(data.generatedAt || '--') + ' · 预览导出，不直接执行</span>';
        el('cfSummary').innerHTML = html;
    }

    function renderItem(item) {
        var type = sqlType(item.sql);
        var badge = TYPE_BADGE[type] || 'badge-default';
        var html = '<div style="border:1px solid rgba(128,128,128,.25);border-radius:8px;padding:10px 12px;margin-bottom:10px;">'
            + '<div><span class="badge ' + badge + '">' + esc(type) + '</span> '
            + '<span class="badge badge-default">主键 ' + esc(item.key || '--') + '</span> '
            + '<strong>' + esc(item.table || '--') + '</strong>'
            + '<span class="panel-sub" style="margin-left:8px;">#' + esc(item.index != null ? item.index : '') + '</span></div>';
        if (item.sql) {
            html += '<pre class="ticket-sql" style="margin:6px 0 0;font-family:Consolas,Menlo,\'Courier New\',monospace;">'
                + esc(item.sql) + '</pre>';
        } else {
            html += '<div class="list-placeholder">未生成语句</div>';
        }
        if (item.note) {
            html += '<div class="panel-sub" style="margin-top:4px;">' + esc(item.note) + '</div>';
        }
        return html + '</div>';
    }

    function renderList(data) {
        var box = el('cfList');
        var items = data.items || [];
        if (!items.length) {
            box.innerHTML = '<div class="list-placeholder">该任务无差异明细或未生成任何修复语句</div>';
            return;
        }
        var html = '';
        for (var i = 0; i < items.length; i++) {
            html += renderItem(items[i] || {});
        }
        box.innerHTML = html;
    }

    window.cfBuild = function () {
        var taskIdBox = el('cfTaskId');
        var taskId = taskIdBox ? String(taskIdBox.value || '').trim() : '';
        if (!taskId) {
            toast('请输入对比任务 ID', 'warning');
            return;
        }
        var statusBox = el('cfStatus');
        var detailStatus = statusBox ? statusBox.value : 'fail';
        var limitBox = el('cfLimit');
        var limit = limitBox ? String(limitBox.value || '').trim() : '20';
        doPoster('/compare-fix/build', { taskId: taskId, detailStatus: detailStatus, limit: limit }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '修复 SQL 生成失败', 'danger');
                return;
            }
            var data = res.data || {};
            renderSummary(data);
            renderList(data);
            lastSqls = [];
            var items = data.items || [];
            for (var i = 0; i < items.length; i++) {
                var sql = (items[i] || {}).sql;
                if (sql) {
                    lastSqls.push(sql);
                }
            }
        });
    };

    window.cfCopyAll = function () {
        if (!lastSqls.length) {
            toast('暂无可复制的修复语句', 'warning');
            return;
        }
        var text = lastSqls.join(';\n') + ';';
        var message = '已复制 ' + lastSqls.length + ' 条修复语句（分号分隔）';
        if (typeof window.copyToClipboard === 'function') {
            window.copyToClipboard(text, { successMessage: message });
        } else if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(text);
            toast(message, 'success');
        } else {
            toast('当前浏览器不支持一键复制，请在语句列表中手动复制', 'warning');
        }
    };
})();
