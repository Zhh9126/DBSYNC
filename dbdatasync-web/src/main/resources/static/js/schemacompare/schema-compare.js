/*
 * DBDataSync · 结构对比（Wave45-A）
 * 依赖全局 doPoster（framework.js）与 bootGrowl；动态内容均做 HTML 转义。
 * 暴露 window.spCompare（开始对比）；差异项 DDL 一键复制（data-ddl 属性 + 事件委托）。
 */
(function () {
    'use strict';

    var CATEGORY_BADGE = {
        MISSING_IN_TARGET: 'badge-warning',
        MISSING_IN_SOURCE: 'badge-error',
        COLUMN_DIFF: 'badge-info'
    };
    var CATEGORY_LABEL = {
        MISSING_IN_TARGET: '目标缺失',
        MISSING_IN_SOURCE: '源缺失',
        COLUMN_DIFF: '列差异'
    };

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

    function renderSummary(data) {
        var s = data.summary || {};
        var html = '<span class="badge badge-info">源表 ' + esc(s.sourceTables != null ? s.sourceTables : 0) + '</span> '
            + '<span class="badge badge-info">目标表 ' + esc(s.targetTables != null ? s.targetTables : 0) + '</span> '
            + '<span class="badge badge-warning">目标缺失 ' + esc(s.missingInTarget != null ? s.missingInTarget : 0) + '</span> '
            + '<span class="badge badge-error">源缺失 ' + esc(s.missingInSource != null ? s.missingInSource : 0) + '</span> '
            + '<span class="badge badge-info">列差异 ' + esc(s.columnDiff != null ? s.columnDiff : 0) + '</span> '
            + '<span class="badge badge-success">结构一致 ' + esc(s.sameTables != null ? s.sameTables : 0) + '</span>'
            + '<span class="panel-sub" style="margin-left:8px;">' + esc(data.comparedAt || '--') + '</span>';
        var notes = data.notes || [];
        for (var i = 0; i < notes.length; i++) {
            html += '<div class="panel-sub" style="margin-top:4px;">' + esc(notes[i]) + '</div>';
        }
        el('spSummary').innerHTML = html;
    }

    function renderItem(item) {
        var category = String(item.category || '');
        var badge = CATEGORY_BADGE[category] || 'badge-info';
        var label = CATEGORY_LABEL[category] || category;
        var html = '<div class="sp-diff-item" style="border:1px solid rgba(128,128,128,.25);border-radius:8px;padding:10px 12px;margin-bottom:10px;">'
            + '<div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">'
            + '<span class="badge ' + badge + '">' + esc(label) + '</span> '
            + '<strong>' + esc(item.table || '') + '</strong>';
        var detail = item.detail || [];
        if (detail.length) {
            var cols = [];
            for (var i = 0; i < detail.length; i++) {
                var d = detail[i] || {};
                var pair = esc(d.column || '') + ': ' + esc(d.sourceType || '');
                if (d.targetType !== null && d.targetType !== undefined && d.targetType !== '') {
                    pair += ' → ' + esc(d.targetType);
                } else {
                    pair += '（目标缺失）';
                }
                cols.push(pair);
            }
            html += '<span class="panel-sub">' + esc(cols.join('；')) + '</span>';
        }
        html += '</div>';
        if (item.ddl) {
            html += '<pre class="ticket-sql" style="margin:6px 0 0;">' + esc(item.ddl) + '</pre>'
                + '<button type="button" class="btn btn-default sp-copy-btn" data-ddl="' + esc(item.ddl) + '" style="margin-top:4px;">'
                + '<i class="fa fa-clipboard" aria-hidden="true"></i> 复制 DDL</button>';
        }
        if (item.note) {
            html += '<div class="panel-sub" style="margin-top:4px;">' + esc(item.note) + '</div>';
        }
        return html + '</div>';
    }

    function renderList(items) {
        var box = el('spList');
        if (!items || !items.length) {
            box.innerHTML = '<div class="list-placeholder">结构一致</div>';
            return;
        }
        var html = '';
        for (var i = 0; i < items.length; i++) {
            html += renderItem(items[i] || {});
        }
        box.innerHTML = html;
    }

    function copyText(text) {
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(text).then(function () {
                toast('DDL 已复制到剪贴板', 'success');
            }, function () {
                toast('复制失败，请手动选择 DDL 文本复制', 'warning');
            });
            return;
        }
        var ta = document.createElement('textarea');
        ta.value = text;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        try {
            document.execCommand('copy');
            toast('DDL 已复制到剪贴板', 'success');
        } catch (e) {
            toast('复制失败，请手动选择 DDL 文本复制', 'warning');
        }
        document.body.removeChild(ta);
    }

    window.spCompare = function () {
        var sourceBox = el('spSource');
        var targetBox = el('spTarget');
        var source = sourceBox ? sourceBox.value : '';
        var target = targetBox ? targetBox.value : '';
        var database = el('spDatabase') ? el('spDatabase').value : '';
        if (!source) {
            toast('请选择源数据源', 'warning');
            return;
        }
        if (!target) {
            toast('请选择目标数据源', 'warning');
            return;
        }
        if (source === target) {
            toast('源与目标数据源相同，请重新选择', 'warning');
            return;
        }
        el('spList').innerHTML = '<div class="list-placeholder">对比中…</div>';
        doPoster('/schema-compare/compare', {
            sourceConnectorId: source,
            targetConnectorId: target,
            database: database
        }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '结构对比失败', 'danger');
                return;
            }
            var data = res.data || {};
            renderSummary(data);
            renderList(data.items || []);
        });
    };

    var page = document.querySelector('.schemacompare-page');
    if (page) {
        page.addEventListener('click', function (e) {
            var btn = e.target.closest ? e.target.closest('.sp-copy-btn') : null;
            if (btn) {
                e.preventDefault();
                copyText(btn.getAttribute('data-ddl') || '');
            }
        });
    }
})();
