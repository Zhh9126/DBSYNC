/*
 * DBDataSync · 自然语言生成 SQL（Wave44-B）
 * 依赖全局 doPoster（framework.js）与 bootGrowl；动态内容均做 HTML 转义，SQL 以 textContent 渲染。
 * 暴露 window.t2Generate（生成）与 window.t2Fill（示例填充），页面加载后不自动执行生成。
 */
(function () {
    'use strict';

    var SAMPLES = [
        '查询 t_order 表中 status 等于 2 的前 10 条数据，按 created_at 倒序',
        '从 t_user 查询姓名和年龄的数据',
        '从 t_user 找 name 包含 张 的前 5 条'
    ];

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

    function joinList(values) {
        var arr = values || [];
        var parts = [];
        for (var i = 0; i < arr.length; i++) {
            if (arr[i] !== null && arr[i] !== undefined && arr[i] !== '') {
                parts.push(String(arr[i]));
            }
        }
        return parts.join('、');
    }

    function renderConditions(conditions) {
        var arr = conditions || [];
        if (!arr.length) {
            return '<span class="panel-sub">--</span>';
        }
        var html = '';
        for (var i = 0; i < arr.length; i++) {
            var c = arr[i] || {};
            html += (i > 0 ? '<br>' : '') + esc(c.clause || '');
        }
        return html;
    }

    function factorRow(label, value) {
        return '<tr class="text-left"><td style="width:110px;">' + esc(label) + '</td><td>' + value + '</td></tr>';
    }

    function render(data) {
        var panel = el('t2Result');
        var sqlBox = el('t2Sql');
        if (!panel || !sqlBox) {
            return;
        }
        var confidence = Number(data.confidence || 0);
        var confBadge = confidence >= 0.8 ? 'badge-success' : (confidence >= 0.5 ? 'badge-warning' : 'badge-error');
        var columns = joinList(data.columns);
        var orderBy = data.orderBy || null;
        var limit = data.limit;
        var notes = data.notes || [];

        sqlBox.textContent = data.sql || '';
        el('t2ConfBadge').innerHTML = '<span class="badge ' + confBadge + '">置信度 '
            + esc(confidence.toFixed(1)) + '</span>';
        el('t2Factors').innerHTML =
            factorRow('表', esc(joinList(data.tables)) || '<span class="panel-sub">--</span>')
            + factorRow('列', columns ? esc(columns) : 'SELECT *')
            + factorRow('条件', renderConditions(data.conditions))
            + factorRow('排序', orderBy ? esc(orderBy.clause || '') : '<span class="panel-sub">--</span>')
            + factorRow('条数', limit ? esc(limit) : '不限');
        var notesHtml = '';
        for (var i = 0; i < notes.length; i++) {
            notesHtml += '<li style="line-height:1.8;">' + esc(notes[i]) + '</li>';
        }
        el('t2Notes').innerHTML = notesHtml
            ? '<span class="panel-sub">说明</span><ul style="margin:4px 0 0;padding-left:18px;">' + notesHtml + '</ul>'
            : '';
        panel.style.display = '';
    }

    window.t2Fill = function (index) {
        var text = SAMPLES[index] || '';
        var input = el('t2Input');
        if (input && text) {
            input.value = text;
        }
    };

    window.t2Generate = function () {
        var input = el('t2Input');
        var description = input ? String(input.value || '').trim() : '';
        if (!description) {
            toast('请输入中文描述', 'warning');
            return;
        }
        doPoster('/text2-sql/generate', { description: description }, function (res) {
            if (res && res.success) {
                render(res.data || {});
            } else {
                toast((res && res.message) || '语句生成失败', 'danger');
            }
        });
    };
})();
