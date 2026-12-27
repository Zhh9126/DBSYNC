/*
 * DBDataSync · SQL 方言智能转换（Wave44-B）
 * 依赖全局 doPoster（framework.js）与 bootGrowl；动态内容均做 HTML 转义。
 * 暴露 window.scConvert（发起转换）与 window.scCopy（一键复制转换后 SQL）。
 */
(function () {
    'use strict';

    var lastConvertedSql = '';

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
        var box = el('scSummary');
        if (!box) {
            return;
        }
        var changes = data.changes || [];
        var notes = data.notes || [];
        box.innerHTML = '<span class="badge badge-info">' + esc(data.sourceType || '') + ' → ' + esc(data.targetType || '') + '</span> '
            + '<span class="badge badge-success">改动 ' + esc(changes.length) + ' 处</span> '
            + '<span class="badge ' + (notes.length ? 'badge-warning' : 'badge-info') + '">提示 ' + esc(notes.length) + ' 项</span>'
            + '<span class="panel-sub" style="margin-left:8px;">' + esc(data.convertedAt || '--') + '</span>';
    }

    function renderChanges(changes) {
        var table = el('scChanges');
        var body = el('scChangesBody');
        var empty = el('scChangesEmpty');
        if (!table || !body) {
            return;
        }
        if (!changes || !changes.length) {
            table.style.display = 'none';
            if (empty) { empty.style.display = ''; }
            return;
        }
        table.style.display = '';
        if (empty) { empty.style.display = 'none'; }
        var html = '';
        for (var i = 0; i < changes.length; i++) {
            var c = changes[i] || {};
            html += '<tr>'
                + '<td><span class="badge badge-info">' + esc(c.rule || '') + '</span></td>'
                + '<td><code>' + esc(c.from || '') + '</code></td>'
                + '<td><code>' + esc(c.to || '') + '</code></td>'
                + '<td>' + esc(c.count != null ? c.count : 0) + '</td>'
                + '</tr>';
        }
        body.innerHTML = html;
    }

    function renderResult(convertedSql) {
        var pre = el('scResult');
        var text = convertedSql === null || convertedSql === undefined ? '' : String(convertedSql);
        lastConvertedSql = text;
        if (pre) {
            pre.innerHTML = text ? esc(text) : '（无输出）';
        }
        var copyBtn = el('scCopy');
        if (copyBtn) {
            copyBtn.style.display = text ? '' : 'none';
        }
    }

    function renderNotes(notes) {
        var box = el('scNotes');
        if (!box) {
            return;
        }
        var html = '';
        if (notes && notes.length) {
            for (var i = 0; i < notes.length; i++) {
                html += '<li style="margin-bottom:6px;">'
                    + '<span class="badge badge-warning"><i class="fa fa-hand-o-right" aria-hidden="true"></i> 人工确认</span> '
                    + '<span style="margin-left:6px;">' + esc(notes[i]) + '</span></li>';
            }
        }
        box.innerHTML = html;
    }

    window.scConvert = function () {
        var sqlBox = el('scSql');
        var sql = sqlBox ? sqlBox.value : '';
        var sourceBox = el('scSource');
        var targetBox = el('scTarget');
        var source = sourceBox ? sourceBox.value : '';
        var target = targetBox ? targetBox.value : '';
        if (!sql || !sql.trim()) {
            toast('请输入待转换的 SQL', 'warning');
            return;
        }
        if (!source || !target) {
            toast('请选择源与目标方言', 'warning');
            return;
        }
        if (source === target) {
            toast('源与目标方言相同', 'warning');
            return;
        }
        doPoster('/sql-convert/convert', { sql: sql, sourceType: source, targetType: target }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || 'SQL 转换失败', 'danger');
                return;
            }
            var data = res.data || {};
            renderSummary(data);
            renderChanges(data.changes || []);
            renderResult(data.convertedSql);
            renderNotes(data.notes || []);
        });
    };

    window.scCopy = function () {
        if (!lastConvertedSql || !lastConvertedSql.trim()) {
            toast('暂无可复制的转换结果', 'warning');
            return;
        }
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(lastConvertedSql).then(function () {
                toast('已复制转换后 SQL', 'success');
            }, function () {
                toast('复制失败，请手动选择复制', 'warning');
            });
        } else {
            toast('当前浏览器不支持一键复制，请手动选择复制', 'warning');
        }
    };
})();
