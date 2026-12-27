/*
 * DBDataSync · 数据资产目录（Wave37-C）
 * 只读聚合：summary / tasks / sources，复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    var TYPE_LABEL = { SYNC: '同步', COMPARE: '对比', ETL: '管道' };
    var TYPE_BADGE = { SYNC: 'badge-info', COMPARE: 'badge-success', ETL: 'badge-warning' };
    var STATE_LABEL = { 0: '待启动', 1: '运行中', 2: '已完成', 3: '异常' };
    var STATE_BADGE = { 0: 'badge-outline', 1: 'badge-info', 2: 'badge-success', 3: 'badge-error' };

    function stateBadge(state) {
        return STATE_BADGE[state] || 'badge-outline';
    }

    function stateLabel(state) {
        return STATE_LABEL[state] || '未知';
    }

    function renderSummary(data) {
        el('catSyncCount').textContent = data.mappingCount != null ? data.mappingCount : '--';
        el('catRunningCount').textContent = data.runningCount != null ? data.runningCount : '--';
        el('catCompareCount').textContent = data.compareCount != null ? data.compareCount : '--';
        el('catEtlCount').textContent = data.etlCount != null ? data.etlCount : '--';
        el('catLastSync').textContent = '最近同步 ' + (data.lastSyncAt || '--');
    }

    function renderTasks(tasks) {
        var body = el('catTaskTable');
        if (!tasks || !tasks.length) {
            body.innerHTML = '<tr><td colspan="4" class="list-placeholder-cell">暂无任务资产</td></tr>';
            return;
        }
        var html = '';
        tasks.forEach(function (t) {
            var type = TYPE_LABEL[t.type] || t.type || '-';
            html += '<tr>'
                + '<td><div class="font-medium">' + esc(t.name || t.id || '-') + '</div></td>'
                + '<td><span class="badge ' + (TYPE_BADGE[t.type] || 'badge-outline') + '">' + esc(type) + '</span></td>'
                + '<td><span class="badge ' + stateBadge(t.state) + '">' + esc(stateLabel(t.state)) + '</span></td>'
                + '<td class="text-tertiary">' + esc(t.updateTime || '-') + '</td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    function renderSources(sources) {
        var box = el('catSourceList');
        if (!sources || !sources.length) {
            box.innerHTML = '<div class="list-placeholder">暂无数据源资产</div>';
            return;
        }
        var html = '';
        sources.forEach(function (s) {
            var role = s.role === 'SOURCE' ? '源' : '目标';
            var roleBadge = s.role === 'SOURCE' ? 'badge-info' : 'badge-success';
            html += '<div class="conn-row">'
                + '<div style="min-width:0">'
                + '<span class="badge ' + roleBadge + '" style="margin-right:8px;">' + esc(role) + '</span>'
                + '<span class="conn-name">' + esc(s.name || s.id) + '</span>'
                + '</div>'
                + '<span class="text-tertiary" style="font-size:11.5px;white-space:nowrap;">' + esc(s.taskCount || 0) + ' 个任务</span>'
                + '</div>';
        });
        box.innerHTML = html;
    }


    function renderLineage(data) {
        var box = el('catLineage');
        if (!box) return;
        var nodes = (data && data.nodes) || [];
        var edges = (data && data.edges) || [];
        if (!edges.length) {
            box.innerHTML = '<div class="list-placeholder">暂无血缘数据（在数据血缘页采集后显示）</div>';
            return;
        }
        var html = '<table class="table"><thead><tr><th>源</th><th style="width:110px;">类型</th><th>目标</th><th style="width:110px;">类型</th><th>关联任务</th></tr></thead><tbody>';
        edges.slice(0, 50).forEach(function (e) {
            html += '<tr>'
                + '<td><div class="font-medium">' + esc(e.source) + '</div></td>'
                + '<td><span class="badge badge-outline">' + esc(nodeTypeOf(nodes, e.source)) + '</span></td>'
                + '<td><div class="font-medium">' + esc(e.target) + '</div></td>'
                + '<td><span class="badge badge-outline">' + esc(nodeTypeOf(nodes, e.target)) + '</span></td>'
                + '<td class="text-tertiary">' + esc(e.label || '-') + '</td>'
                + '</tr>';
        });
        html += '</tbody></table>';
        box.innerHTML = html;
    }

    function nodeTypeOf(nodes, id) {
        for (var i = 0; i < nodes.length; i++) {
            if (nodes[i].id === id) { return nodes[i].type || 'TABLE'; }
        }
        return 'TABLE';
    }

    window.catRefresh = function () {
        doPoster('/catalog/summary', {}, function (res) {
            if (res && res.success) {
                renderSummary(res.data || {});
            }
        });
        doPoster('/catalog/tasks', {}, function (res) {
            if (res && res.success) {
                renderTasks(res.data || []);
            }
        });
        doPoster('/catalog/sources', {}, function (res) {
            if (res && res.success) {
                renderSources(res.data || []);
            }
        });
        doPoster('/catalog/lineage', {}, function (res) {
            if (res && res.success) {
                renderLineage(res.data || {});
            }
        });
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', catRefresh);
    } else {
        catRefresh();
    }
})();
