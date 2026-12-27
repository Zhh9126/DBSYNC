/*
 * DBDataSync · 数据血缘图（Wave43-A）
 * 分层 DAG 画布：节点按“源→目标”分层、同层纵向排布，度数越大边框越粗，
 * 悬停节点高亮相连边；画布结构与样式复用 etl-pipeline.css。
 * 数据来自 POST /catalog/lineage（DataCatalogController），依赖全局 doPoster（framework.js）。
 */
(function () {
    'use strict';

    var NODE_W = 168;
    var NODE_H = 54;
    var GAP_X = 72;
    var GAP_Y = 28;
    var PAD = 32;
    var NODE_LIMIT = 60;

    var state = {
        nodes: [],
        edges: [],
        positions: {},
        degrees: {},
        loading: false
    };

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function showError(message) {
        var box = el('lgError');
        if (!box) return;
        box.textContent = message || '';
        if (message) box.classList.remove('hidden'); else box.classList.add('hidden');
    }

    function setSubtitle(text) {
        var node = el('lgSubtitle');
        if (node) node.textContent = text || '';
    }

    function typeMeta(type) {
        if (type === 'DATABASE') {
            return { label: '库', badge: 'badge badge-warning', cls: 'ticket', icon: 'fa-database' };
        }
        return { label: '表', badge: 'badge badge-info', cls: 'compare', icon: 'fa-table' };
    }

    function borderWidth(degree) {
        return 1 + Math.min(3, Math.floor((degree || 0) / 4));
    }

    /* ---------------- 分层布局 ---------------- */

    function computeLayout(nodes, edges) {
        var byId = {};
        nodes.forEach(function (n) { byId[n.id] = true; });
        var upstream = {};
        edges.forEach(function (e) {
            if (!byId[e.source] || !byId[e.target] || e.source === e.target) return;
            if (!upstream[e.target]) upstream[e.target] = [];
            if (upstream[e.target].indexOf(e.source) < 0) upstream[e.target].push(e.source);
        });
        var depth = {};
        function calc(id, seen) {
            if (depth[id] !== undefined) return depth[id];
            seen = seen || {};
            if (seen[id]) return 0;
            seen[id] = true;
            var d = 0;
            (upstream[id] || []).forEach(function (up) {
                d = Math.max(d, calc(up, seen) + 1);
            });
            depth[id] = d;
            return d;
        }
        nodes.forEach(function (n) { calc(n.id); });
        var levels = {};
        nodes.forEach(function (n) {
            var d = depth[n.id] || 0;
            if (!levels[d]) levels[d] = [];
            levels[d].push(n);
        });
        var pos = {};
        Object.keys(levels).map(Number).sort(function (a, b) { return a - b; }).forEach(function (lvl) {
            levels[lvl].forEach(function (n, idx) {
                pos[n.id] = { x: PAD + lvl * (NODE_W + GAP_X), y: PAD + idx * (NODE_H + GAP_Y) };
            });
        });
        return pos;
    }

    /* ---------------- 渲染 ---------------- */

    function render() {
        var nodesBox = el('lgNodes');
        var svg = el('lgEdges');
        var canvas = el('lgCanvas');
        var empty = el('lgEmpty');
        if (!nodesBox || !svg || !canvas) return;
        if (!state.nodes.length) {
            nodesBox.innerHTML = '';
            svg.innerHTML = '';
            canvas.style.width = '100%';
            canvas.style.height = '100%';
            if (empty) {
                empty.classList.remove('hidden');
                empty.textContent = '暂无血缘数据';
            }
            return;
        }
        if (empty) empty.classList.add('hidden');

        var html = '';
        var maxX = 0;
        var maxY = 0;
        state.nodes.forEach(function (n) {
            var p = state.positions[n.id] || { x: PAD, y: PAD };
            var meta = typeMeta(n.type);
            var degree = state.degrees[n.id] || 0;
            maxX = Math.max(maxX, p.x + NODE_W);
            maxY = Math.max(maxY, p.y + NODE_H);
            html += '<div class="etl-node lg-node etl-node--' + meta.cls + '" data-id="' + esc(n.id) + '" tabindex="0"'
                + ' role="button" aria-label="血缘节点 ' + esc(n.name || n.id) + '，' + meta.label + '级，度数 ' + degree + '"'
                + ' style="left:' + p.x + 'px;top:' + p.y + 'px;width:' + NODE_W + 'px;height:' + NODE_H
                + 'px;border-width:' + borderWidth(degree) + 'px">'
                + '<span class="etl-node-icon"><i class="fa ' + meta.icon + '" aria-hidden="true"></i></span>'
                + '<span class="etl-node-body"><span class="lg-node-name" title="' + esc(n.name || n.id) + '">'
                + esc(n.name || n.id) + '</span>'
                + '<span class="etl-node-meta"><span class="' + meta.badge + '">' + meta.label + '</span> 度数 ' + degree + '</span></span>'
                + '</div>';
        });
        nodesBox.innerHTML = html;

        var width = Math.max(maxX + 48, 720);
        var height = Math.max(maxY + 48, 360);
        canvas.style.width = width + 'px';
        canvas.style.height = height + 'px';
        svg.setAttribute('width', width);
        svg.setAttribute('height', height);
        svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
        renderEdges();
        bindHover();
    }

    function renderEdges() {
        var svg = el('lgEdges');
        if (!svg) return;
        var pos = state.positions;
        var parts = '<defs>'
            + '<marker id="lgArrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
            + '<path d="M 0 0 L 10 5 L 0 10 z" class="etl-arrow"></path></marker>'
            + '<marker id="lgArrowHi" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
            + '<path d="M 0 0 L 10 5 L 0 10 z" class="lg-arrow-hi"></path></marker>'
            + '</defs>';
        state.edges.forEach(function (e) {
            var from = pos[e.source];
            var to = pos[e.target];
            if (!from || !to || e.source === e.target) return;
            var x1 = from.x + NODE_W;
            var y1 = from.y + NODE_H / 2;
            var x2 = to.x;
            var y2 = to.y + NODE_H / 2;
            var dx = Math.max(28, Math.abs(x2 - x1) / 2);
            parts += '<path class="etl-edge" data-source="' + esc(e.source) + '" data-target="' + esc(e.target) + '"'
                + ' d="M ' + x1 + ' ' + y1 + ' C ' + (x1 + dx) + ' ' + y1 + ', ' + (x2 - dx) + ' ' + y2 + ', ' + x2 + ' ' + y2 + '"'
                + ' marker-end="url(#lgArrow)">'
                + (e.label ? '<title>' + esc(e.label) + '</title>' : '')
                + '</path>';
        });
        svg.innerHTML = parts;
    }

    /* ---------------- 悬停高亮 ---------------- */

    function bindHover() {
        var nodesBox = el('lgNodes');
        if (!nodesBox) return;
        Array.prototype.forEach.call(nodesBox.querySelectorAll('.etl-node'), function (node) {
            var id = node.getAttribute('data-id');
            node.addEventListener('mouseenter', function () { setHighlight(id, true); });
            node.addEventListener('mouseleave', function () { setHighlight(id, false); });
            node.addEventListener('focus', function () { setHighlight(id, true); });
            node.addEventListener('blur', function () { setHighlight(id, false); });
        });
    }

    function setHighlight(id, on) {
        if (!id) return;
        var nodesBox = el('lgNodes');
        var svg = el('lgEdges');
        if (!nodesBox || !svg) return;
        Array.prototype.forEach.call(nodesBox.querySelectorAll('.etl-node'), function (node) {
            if (node.getAttribute('data-id') === id) node.classList.toggle('is-hi', on);
        });
        Array.prototype.forEach.call(svg.querySelectorAll('.etl-edge'), function (path) {
            if (path.getAttribute('data-source') === id || path.getAttribute('data-target') === id) {
                path.classList.toggle('is-hi', on);
                path.setAttribute('marker-end', on ? 'url(#lgArrowHi)' : 'url(#lgArrow)');
            }
        });
    }

    /* ---------------- 加载 ---------------- */

    function applyData(data) {
        var nodes = (data && data.nodes) || [];
        var edges = (data && data.edges) || [];
        var valid = {};
        state.nodes = [];
        state.degrees = {};
        nodes.forEach(function (n) {
            if (!n || !n.id) return;
            valid[n.id] = true;
            state.nodes.push(n);
            state.degrees[n.id] = typeof n.degree === 'number' ? n.degree : 0;
        });
        state.edges = edges.filter(function (e) {
            return e && valid[e.source] && valid[e.target] && e.source !== e.target;
        });
        state.positions = computeLayout(state.nodes, state.edges);
        render();
        setSubtitle(state.nodes.length + ' 个节点 · ' + state.edges.length + ' 条依赖边 · 全量血缘 ' + ((data && data.total) || 0) + ' 条');
    }

    function resetToEmpty() {
        state.nodes = [];
        state.edges = [];
        state.positions = {};
        render();
        setSubtitle('未加载到血缘数据');
    }

    window.lgRefresh = function () {
        if (state.loading) return;
        state.loading = true;
        setSubtitle('正在加载血缘数据…');
        var req = doPoster('/catalog/lineage', { limit: NODE_LIMIT }, function (res) {
            state.loading = false;
            if (!res || !res.success) {
                showError((res && res.message) || '加载血缘数据失败');
                resetToEmpty();
                return;
            }
            showError('');
            applyData(res.data);
        });
        if (req && typeof req.fail === 'function') {
            req.fail(function () {
                state.loading = false;
                showError('加载血缘数据失败');
                resetToEmpty();
            });
        }
    };

    function boot() {
        if (!el('lgCanvas')) return;
        window.lgRefresh();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        boot();
    }
})();
