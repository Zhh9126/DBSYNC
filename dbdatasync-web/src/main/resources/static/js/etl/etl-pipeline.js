/*
 * DBDataSync · ETL 管道编排（Wave35 / Wave37）
 * DAG 画布：节点拖动、自动布局、依赖连线；属性面板；运行与历史。
 * Wave37：管道定义导出下载、JSON 文件导入与列表克隆。
 * 依赖全局 doPoster（framework.js）与 jQuery。
 */
(function () {
    'use strict';

    var NODE_W = 196;
    var NODE_H = 64;
    var TYPE_META = {
        SQL: { label: 'SQL 步骤', icon: 'fa-terminal', cls: 'sql' },
        SYNC_TASK: { label: '数据同步', icon: 'fa-exchange', cls: 'sync' },
        COMPARE_TASK: { label: '数据对比', icon: 'fa-check-circle-o', cls: 'compare' },
        SQL_TICKET: { label: 'SQL 工单', icon: 'fa-tasks', cls: 'ticket' },
        NOTICE: { label: '通知', icon: 'fa-bell-o', cls: 'notice' }
    };
    var state = {
        pipelines: [],
        current: null,
        selectedId: null,
        positions: {},
        results: {},
        runs: [],
        loading: false,
        drag: null,
        suppressClick: false
    };

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function clone(obj) {
        return JSON.parse(JSON.stringify(obj));
    }

    function showError(message) {
        var box = el('etlError');
        if (!box) return;
        box.textContent = message || '';
        if (message) box.classList.remove('hidden'); else box.classList.add('hidden');
    }

    function clearError() {
        showError('');
    }

    function toast(message, type) {
        if (typeof window.bootGrowl === 'function') {
            window.bootGrowl(message, type || 'success');
        }
    }

    function steps() {
        return state.current && state.current.steps ? state.current.steps : [];
    }

    function selectedNode() {
        if (!state.current || !state.selectedId) return null;
        var list = steps();
        for (var i = 0; i < list.length; i++) {
            if (list[i].id === state.selectedId) return list[i];
        }
        return null;
    }

    function typeMeta(type) {
        return TYPE_META[type] || TYPE_META.SQL;
    }

    function statusClass(status) {
        if (status === 'SUCCESS') return 'success';
        if (status === 'FAILED') return 'failed';
        if (status === 'SKIPPED') return 'skipped';
        return 'idle';
    }

    /* ---------------- 布局 ---------------- */

    function computeAutoLayout(list) {
        var byId = {};
        list.forEach(function (s) { byId[s.id] = s; });
        var depth = {};
        function calc(id, seen) {
            if (depth[id] !== undefined) return depth[id];
            seen = seen || {};
            if (seen[id]) return 0;
            seen[id] = true;
            var node = byId[id];
            var d = 0;
            var deps = node && node.dependsOn ? node.dependsOn : [];
            deps.forEach(function (dep) {
                if (byId[dep]) d = Math.max(d, calc(dep, seen) + 1);
            });
            depth[id] = d;
            return d;
        }
        list.forEach(function (s) { calc(s.id); });
        var levels = {};
        list.forEach(function (s) {
            var d = depth[s.id] || 0;
            if (!levels[d]) levels[d] = [];
            levels[d].push(s.id);
        });
        var pos = {};
        Object.keys(levels).map(Number).sort(function (a, b) { return a - b; }).forEach(function (lvl) {
            levels[lvl].forEach(function (id, idx) {
                pos[id] = { x: 32 + lvl * (NODE_W + 56), y: 32 + idx * (NODE_H + 44) };
            });
        });
        return pos;
    }

    function normalizePositions(list, saved) {
        var auto = computeAutoLayout(list);
        var out = {};
        list.forEach(function (s) {
            var p = saved && saved[s.id];
            out[s.id] = (p && typeof p.x === 'number' && typeof p.y === 'number')
                ? { x: p.x, y: p.y } : auto[s.id];
        });
        return out;
    }

    function positionsKey(id) {
        return 'etl.positions.' + id;
    }

    function loadPositions(id) {
        if (!id) return null;
        try {
            var raw = window.localStorage.getItem(positionsKey(id));
            return raw ? JSON.parse(raw) : null;
        } catch (e) {
            return null;
        }
    }

    function savePositions() {
        if (!state.current || !state.current.id) return;
        try {
            window.localStorage.setItem(positionsKey(state.current.id), JSON.stringify(state.positions));
        } catch (e) { /* 忽略存储失败 */ }
    }

    /* ---------------- 列表 ---------------- */

    function renderList() {
        var box = el('etlList');
        var count = el('etlCount');
        if (count) count.textContent = String(state.pipelines.length);
        if (!box) return;
        if (!state.pipelines.length) {
            box.innerHTML = '<div class="etl-placeholder">暂无管道。点击右上角“新建管道”，或在右侧填写后保存。</div>';
            return;
        }
        var html = '';
        state.pipelines.forEach(function (p) {
            var active = state.current && state.current.id === p.id;
            var n = (p.steps || []).length;
            var schedule = p.cron ? ('定时 ' + esc(p.cron) + (p.enabled ? '' : '（停用）')) : '仅手动';
            var status = p.lastRunStatus;
            html += '<button type="button" class="etl-list-item' + (active ? ' is-active' : '') + '" data-id="' + esc(p.id) + '"'
                + (active ? ' aria-current="true"' : '') + '>'
                + '<span class="etl-list-item-head"><span class="etl-list-item-name">' + esc(p.name) + '</span>'
                + (status ? '<span class="etl-status etl-status--' + statusClass(status) + '">' + esc(status === 'SUCCESS' ? '成功' : '失败') + '</span>' : '')
                + '</span>'
                + '<span class="etl-list-item-meta">' + n + ' 个节点 · ' + schedule + '</span>'
                + '<span class="etl-clone-btn" data-id="' + esc(p.id) + '" title="克隆管道" style="font-size:11px;color:var(--label-2);cursor:pointer">克隆</span>'
                + '</button>';
        });
        box.innerHTML = html;
    }

    /* ---------------- 画布 ---------------- */

    function renderCanvas() {
        var nodesBox = el('etlNodes');
        var svg = el('etlEdges');
        var canvas = el('etlCanvas');
        var empty = el('etlCanvasEmpty');
        var list = steps();
        var c = state.current;
        if (!nodesBox || !svg || !canvas) return;

        var title = el('etlTitle');
        var subtitle = el('etlSubtitle');
        if (title) title.textContent = c ? (c.name || '未命名管道') : '未选择管道';
        if (subtitle) {
            subtitle.textContent = c
                ? (list.length + ' 个节点 · 数据源 ' + (c.connectorName || c.connectorId || '未选择')
                    + ' · ' + (c.cron ? ('定时 ' + c.cron + (c.enabled ? '（已启用）' : '（未启用）')) : '仅手动运行'))
                : '从左侧选择管道，或新建一个管道开始编排';
        }
        el('etlAddNodeBtn').disabled = !c;
        el('etlAutoLayoutBtn').disabled = !c;
        el('etlRunBtn').disabled = !c || !c.id || state.loading;

        if (!c) {
            nodesBox.innerHTML = '';
            svg.innerHTML = '';
            if (empty) { empty.classList.remove('hidden'); }
            return;
        }
        if (empty) { empty.classList.add('hidden'); }
        if (!list.length) {
            nodesBox.innerHTML = '<div class="etl-placeholder etl-placeholder--canvas">当前管道还没有节点，点击工具栏“添加节点”开始编排。</div>';
            svg.innerHTML = '';
            return;
        }
        if (state.selectedId && !list.some(function (s) { return s.id === state.selectedId; })) {
            state.selectedId = null;
        }

        var html = '';
        var maxX = 0;
        var maxY = 0;
        list.forEach(function (s) {
            var p = state.positions[s.id] || { x: 32, y: 32 };
            maxX = Math.max(maxX, p.x + NODE_W);
            maxY = Math.max(maxY, p.y + NODE_H);
            var meta = typeMeta(s.type);
            var st = state.results[s.id];
            var sc = st ? st.status : '';
            var scText = sc === 'SUCCESS' ? '成功' : sc === 'FAILED' ? '失败' : sc === 'SKIPPED' ? '已跳过' : '';
            var deps = (s.dependsOn || []).filter(function (d) { return d && d !== s.id; });
            html += '<div class="etl-node etl-node--' + meta.cls
                + (state.selectedId === s.id ? ' is-selected' : '')
                + (sc ? ' is-' + statusClass(sc) : '')
                + '" data-id="' + esc(s.id) + '" tabindex="0" role="button"'
                + ' aria-label="节点 ' + esc(s.name || s.id) + '，' + esc(meta.label) + (scText ? '，' + scText : '') + '"'
                + ' style="left:' + p.x + 'px;top:' + p.y + 'px">'
                + '<span class="etl-node-icon"><i class="fa ' + meta.icon + '" aria-hidden="true"></i></span>'
                + '<span class="etl-node-body"><span class="etl-node-name" title="' + esc(s.name || s.id) + '">' + esc(s.name || s.id) + '</span>'
                + '<span class="etl-node-meta">' + esc(meta.label) + (scText ? ' · ' + scText : '') + (deps.length ? ' · 依赖 ' + esc(deps.join('、')) : '') + '</span></span>'
                + '<span class="etl-node-state" title="' + esc(st ? (st.message || scText) : '未运行') + '"></span>'
                + '</div>';
        });
        nodesBox.innerHTML = html;

        var width = Math.max(maxX + 48, 560);
        var height = Math.max(maxY + 48, 320);
        canvas.style.width = width + 'px';
        canvas.style.height = height + 'px';
        svg.setAttribute('width', width);
        svg.setAttribute('height', height);
        svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
        renderEdges();
    }

    function renderEdges() {
        var svg = el('etlEdges');
        if (!svg) return;
        var list = steps();
        var parts = '<defs><marker id="etlArrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
            + '<path d="M 0 0 L 10 5 L 0 10 z" class="etl-arrow"></path></marker></defs>';
        list.forEach(function (s) {
            var to = state.positions[s.id];
            if (!to) return;
            (s.dependsOn || []).forEach(function (dep) {
                var from = state.positions[dep];
                if (!from) return;
                var x1 = from.x + NODE_W;
                var y1 = from.y + NODE_H / 2;
                var x2 = to.x;
                var y2 = to.y + NODE_H / 2;
                var dx = Math.max(28, Math.abs(x2 - x1) / 2);
                parts += '<path class="etl-edge" d="M ' + x1 + ' ' + y1 + ' C ' + (x1 + dx) + ' ' + y1 + ', '
                    + (x2 - dx) + ' ' + y2 + ', ' + x2 + ' ' + y2 + '" marker-end="url(#etlArrow)"></path>';
            });
        });
        svg.innerHTML = parts;
    }

    /* ---------------- 属性面板 ---------------- */

    function updateNodeFieldVisibility() {
        var node = selectedNode();
        var type = node ? (node.type || 'SQL') : 'SQL';
        var refField = el('etlNodeRefField');
        var sqlField = el('etlNodeSqlField');
        if (refField) refField.classList.toggle('hidden', type === 'SQL');
        if (sqlField) sqlField.classList.toggle('hidden', type !== 'SQL' && type !== 'NOTICE');
        var timeoutField = el('etlNodeTimeoutField');
        if (timeoutField) timeoutField.classList.toggle('hidden', type !== 'SQL');
        var hint = el('etlRefHint');
        if (hint) {
            hint.textContent = type === 'SYNC_TASK' ? '填写数据同步任务 ID；管道运行到此节点时调用“启动任务”。'
                : type === 'COMPARE_TASK' ? '填写数据对比任务 ID；管道运行到此节点时调用“启动任务”。'
                    : type === 'SQL_TICKET' ? '填写 SQL 工单 ID；工单需处于“已通过审批”或“执行失败”状态。'
                        : '';
        }
    }

    function renderInspector() {
        var node = selectedNode();
        var form = el('etlNodeForm');
        var empty = el('etlNodeEmpty');
        if (!form || !empty) return;
        if (!node) {
            form.classList.add('hidden');
            empty.classList.remove('hidden');
            return;
        }
        empty.classList.add('hidden');
        form.classList.remove('hidden');
        el('etlNodeId').textContent = node.id;
        el('etlNodeName').value = node.name || '';
        el('etlNodeType').value = node.type || 'SQL';
        el('etlNodeRef').value = node.refId || '';
        el('etlNodeSql').value = (node.type === 'NOTICE' ? (node.content || '') : (node.sql || ''));
        el('etlNodeRetry').value = String(node.retryCount || 0);
        el('etlNodeTimeout').value = String(node.timeoutSeconds || 0);
        updateNodeFieldVisibility();
        var sqlLabel = document.querySelector('label[for="etlNodeSql"]');
        if (sqlLabel && selectedNode()) {
            sqlLabel.textContent = (selectedNode().type === 'NOTICE') ? '通知内容' : 'SQL';
        }
        renderNodeDeps();
        var rerunBtn = el('etlRerunBtn');
        if (rerunBtn) rerunBtn.disabled = state.loading || !state.current || !state.current.id;
    }

    function renderNodeDeps() {
        var box = el('etlNodeDeps');
        var node = selectedNode();
        if (!box) return;
        if (!node) { box.innerHTML = ''; return; }
        var list = steps();
        var others = list.filter(function (s) { return s.id !== node.id; });
        if (!others.length) {
            box.innerHTML = '<p class="etl-help">暂无其它节点。先添加节点，再设置依赖关系。</p>';
            return;
        }
        var deps = node.dependsOn || [];
        var html = '';
        others.forEach(function (o) {
            var checked = deps.indexOf(o.id) >= 0;
            var blocked = !checked && dependsTransitively(o.id, node.id);
            html += '<label class="etl-dep' + (blocked ? ' is-disabled' : '') + '" title="' + (blocked ? '该节点已依赖当前节点，勾选会形成循环依赖' : '') + '">'
                + '<input type="checkbox" value="' + esc(o.id) + '"' + (checked ? ' checked' : '') + (blocked ? ' disabled' : '') + '>'
                + '<span class="etl-dep-name">' + esc(o.name || o.id) + '</span>'
                + '<span class="etl-dep-id">' + esc(o.id) + '</span>'
                + '</label>';
        });
        box.innerHTML = html;
    }

    /** startId 是否（直接或间接）依赖 targetId */
    function dependsTransitively(startId, targetId) {
        var byId = {};
        steps().forEach(function (s) { byId[s.id] = s; });
        var stack = [startId];
        var seen = {};
        while (stack.length) {
            var cur = stack.pop();
            if (seen[cur]) continue;
            seen[cur] = true;
            var node = byId[cur];
            var deps = node && node.dependsOn ? node.dependsOn : [];
            for (var i = 0; i < deps.length; i++) {
                if (deps[i] === targetId) return true;
                stack.push(deps[i]);
            }
        }
        return false;
    }

    function fillPipelineForm() {
        var c = state.current || {};
        if (el('etlName')) el('etlName').value = c.name || '';
        if (el('etlDescription')) el('etlDescription').value = c.description || '';
        if (el('etlCron')) el('etlCron').value = c.cron || '';
        if (el('etlEnabled')) el('etlEnabled').checked = !!c.enabled;
        if (el('etlNotifyFail')) el('etlNotifyFail').checked = !!c.notifyOnFail;
        if (el('etlRetry')) el('etlRetry').value = String(c.retryCount || 0);
        var sel = el('etlConnector');
        if (sel) {
            var target = c.connectorId || '';
            var found = false;
            for (var i = 0; i < sel.options.length; i++) {
                if (sel.options[i].value === target) { sel.selectedIndex = i; found = true; break; }
            }
            if (!found && target) {
                var opt = document.createElement('option');
                opt.value = target;
                opt.textContent = c.connectorName || target;
                sel.appendChild(opt);
                sel.value = target;
            } else if (!target) {
                sel.value = '';
            }
        }
        renderScheduleNote();
    }

    function renderScheduleNote() {
        var note = el('etlScheduleNote');
        if (!note) return;
        var c = state.current;
        if (!c) { note.textContent = ''; return; }
        var cron = c.cron ? String(c.cron).trim() : '';
        var enabled = !!c.enabled;
        if (cron && enabled) {
            note.textContent = '已启用定时调度：cron ' + cron + '。保存后由平台调度器按此表达式自动运行，运行记录标记为“定时”。';
        } else if (cron && !enabled) {
            note.textContent = '已填写 cron 但未启用定时调度，当前仅支持手动运行。勾选“启用定时调度”后生效。';
        } else {
            note.textContent = '未配置 cron：管道仅支持手动运行。';
        }
    }

    function updateSubtitleOnly() {
        var c = state.current;
        var subtitle = el('etlSubtitle');
        if (c && subtitle) {
            subtitle.textContent = steps().length + ' 个节点 · 数据源 ' + (c.connectorName || c.connectorId || '未选择')
                + ' · ' + (c.cron ? ('定时 ' + c.cron + (c.enabled ? '（已启用）' : '（未启用）')) : '仅手动运行');
        }
    }

    /* ---------------- 运行历史 ---------------- */

    function renderRuns() {
        var box = el('etlRuns');
        if (!box) return;
        if (!state.current || !state.current.id) {
            box.innerHTML = '<div class="etl-placeholder">保存管道后可查看运行记录。</div>';
            return;
        }
        if (!state.runs || !state.runs.length) {
            box.innerHTML = '<div class="etl-placeholder">暂无运行记录。点击画布上方“运行管道”开始第一次运行。</div>';
            return;
        }
        var html = '';
        state.runs.forEach(function (r, idx) {
            var results = r.results || [];
            html += '<details class="etl-run"' + (idx === 0 ? ' open' : '') + '>'
                + '<summary class="etl-run-summary">'
                + '<span class="etl-status etl-status--' + statusClass(r.status) + '">' + esc(r.status === 'SUCCESS' ? '成功' : '失败') + '</span>'
                + '<span class="etl-run-time">' + esc(r.startedAt || '') + '</span>'
                + '<span class="etl-run-tag">' + esc(r.trigger === 'SCHEDULE' ? '定时' : '手动') + '</span>'
                + '</summary>'
                + '<div class="etl-run-body">'
                + '<p class="etl-run-meta">' + esc(r.runId || '') + ' · ' + esc(r.operator || '-') + ' · 耗时 ' + (r.elapsedMillis != null ? esc(r.elapsedMillis) + ' ms' : '-') + '</p>'
                + '<p class="etl-run-msg">' + esc(r.message || '') + '</p>'
                + '<ul class="etl-run-steps">';
            results.forEach(function (s) {
                html += '<li class="etl-run-step">'
                    + '<span class="etl-dot etl-dot--' + statusClass(s.status) + '"></span>'
                    + '<span class="etl-run-step-name">' + esc(s.name || s.id) + '</span>'
                    + '<span class="etl-run-step-msg">' + esc(s.message || '') + (s.elapsedMillis != null ? ' · ' + esc(s.elapsedMillis) + ' ms' : '') + '</span>'
                    + '</li>';
            });
            html += '</ul></div></details>';
        });
        box.innerHTML = html;
    }

    function loadRuns() {
        if (!state.current || !state.current.id) {
            state.runs = [];
            renderRuns();
            return;
        }
        var pipelineId = state.current.id;
        doPoster('/etl-pipeline/runs', { pipelineId: pipelineId, limit: 20 }, function (res) {
            if (!state.current || state.current.id !== pipelineId) return;
            if (!res || !res.success) { state.runs = []; renderRuns(); return; }
            state.runs = res.data || [];
            renderRuns();
        });
    }

    /* ---------------- 选中与视图刷新 ---------------- */

    function refreshAllViews() {
        renderList();
        renderCanvas();
        renderInspector();
        updateSubtitleOnly();
    }

    function selectNode(id) {
        if (!state.current) return;
        var exists = steps().some(function (s) { return s.id === id; });
        state.selectedId = exists ? id : null;
        renderInspector();
        renderCanvas();
        switchTab('node');
    }

    function applyRunResults(current) {
        state.results = {};
        (current && current.lastRunResults ? current.lastRunResults : []).forEach(function (r) {
            state.results[r.id] = r;
        });
    }

    window.etlSelect = function (id) {
        id = id || (state.current && state.current.id);
        if (!id) return;
        var src = null;
        state.pipelines.forEach(function (p) { if (p.id === id) src = p; });
        if (!src) return;
        clearError();
        var c = clone(src);
        if (!c.steps) c.steps = [];
        state.current = c;
        state.selectedId = null;
        state.positions = normalizePositions(c.steps, loadPositions(c.id));
        applyRunResults(c);
        state.runs = [];
        refreshAllViews();
        fillPipelineForm();
        loadRuns();
        switchTab('pipeline');
    };

    window.etlNewPipeline = function () {
        clearError();
        state.current = {
            id: '', name: '', description: '', connectorId: '', connectorName: '',
            cron: '', enabled: false, retryCount: 0,
            steps: [{ id: 'n1', name: '步骤 1', type: 'SQL', sql: '', refId: null, retryCount: 0, dependsOn: [] }]
        };
        state.selectedId = 'n1';
        state.positions = computeAutoLayout(state.current.steps);
        state.results = {};
        state.runs = [];
        refreshAllViews();
        fillPipelineForm();
        renderRuns();
        switchTab('pipeline');
        if (el('etlName')) el('etlName').focus();
    };

    window.etlRevertPipeline = function () {
        if (state.current && state.current.id) {
            etlSelect(state.current.id);
        } else if (state.pipelines.length) {
            etlSelect(state.pipelines[0].id);
        } else {
            etlNewPipeline();
        }
    };

    window.etlRefresh = function () {
        clearError();
        doPoster('/etl-pipeline/list', {}, function (res) {
            if (!res || !res.success) {
                showError((res && res.message) || '加载 ETL 管道失败');
                renderList();
                return;
            }
            state.pipelines = res.data || [];
            var curId = state.current && state.current.id;
            if (curId) {
                var exists = state.pipelines.some(function (p) { return p.id === curId; });
                if (exists) { etlSelect(curId); return; }
                state.current = null;
                state.selectedId = null;
                state.results = {};
                state.runs = [];
                refreshAllViews();
                fillPipelineForm();
                renderRuns();
            } else if (state.current) {
                // 新建状态：刷新列表但不覆盖正在编辑的内容
                renderList();
            } else {
                refreshAllViews();
                fillPipelineForm();
                if (state.pipelines.length) etlSelect(state.pipelines[0].id);
            }
        });
    };

    window.etlApplyAutoLayout = function () {
        if (!state.current) return;
        state.positions = computeAutoLayout(steps());
        savePositions();
        renderCanvas();
    };

    window.etlAddNode = function () {
        if (!state.current) return;
        var list = steps();
        var used = {};
        var maxNum = 0;
        list.forEach(function (s) {
            used[s.id] = true;
            var m = /^n(\d+)$/.exec(s.id || '');
            if (m) maxNum = Math.max(maxNum, parseInt(m[1], 10));
        });
        var next = maxNum + 1;
        while (used['n' + next]) next++;
        var id = 'n' + next;
        var maxY = 0;
        list.forEach(function (s) {
            var p = state.positions[s.id];
            if (p) maxY = Math.max(maxY, p.y + NODE_H);
        });
        state.positions[id] = { x: 32, y: list.length ? maxY + 44 : 32 };
        state.current.steps.push({
            id: id, name: '步骤 ' + next, type: 'SQL', sql: '', refId: null, retryCount: 0, dependsOn: []
        });
        state.selectedId = id;
        savePositions();
        renderCanvas();
        renderInspector();
        switchTab('node');
        if (el('etlNodeName')) el('etlNodeName').focus();
    };

    window.etlDeleteNode = function () {
        var node = selectedNode();
        if (!node) return;
        var downstream = steps().filter(function (s) {
            return s.id !== node.id && (s.dependsOn || []).indexOf(node.id) >= 0;
        });
        if (downstream.length && !window.confirm('节点“' + (node.name || node.id) + '”被其它节点依赖，删除后将同时移除这些依赖。继续？')) {
            return;
        }
        state.current.steps = steps().filter(function (s) { return s.id !== node.id; });
        state.current.steps.forEach(function (s) {
            if (s.dependsOn && s.dependsOn.length) {
                s.dependsOn = s.dependsOn.filter(function (d) { return d !== node.id; });
            }
        });
        delete state.positions[node.id];
        delete state.results[node.id];
        state.selectedId = null;
        savePositions();
        refreshAllViews();
    };

    /* ---------------- 保存与运行 ---------------- */

    function syncPipelineFormToCurrent() {
        var c = state.current;
        if (!c) return null;
        c.name = el('etlName').value.trim();
        c.description = el('etlDescription').value.trim();
        c.cron = el('etlCron').value.trim();
        c.enabled = !!el('etlEnabled').checked;
        var nf = el('etlNotifyFail');
        if (nf) c.notifyOnFail = !!nf.checked;
        c.retryCount = parseInt(el('etlRetry').value, 10) || 0;
        var sel = el('etlConnector');
        if (sel) {
            c.connectorId = sel.value;
            c.connectorName = sel.selectedIndex >= 0 ? sel.options[sel.selectedIndex].textContent : '';
        }
        return c;
    }

    function cleanSteps(list) {
        return list.map(function (s) {
            var type = s.type || 'SQL';
            var clean = {
                id: s.id,
                name: (s.name || s.id || '').trim() || s.id,
                type: type,
                sql: type === 'SQL' ? (s.sql || '').trim() : null,
                content: type === 'NOTICE' ? (s.content || s.sql || '').trim() : null,
                refId: type === 'SQL' ? null : (s.refId || '').trim() || null,
                retryCount: parseInt(s.retryCount, 10) || 0,
                dependsOn: (s.dependsOn || []).filter(function (d) { return d && d !== s.id; })
            };
            if (type === 'SQL') clean.timeoutSeconds = parseInt(s.timeoutSeconds, 10) || 0;
            return clean;
        });
    }

    function validateBeforeSave(c) {
        if (!c.name) return '请填写管道名称（右侧“管道设置”）。';
        if (c.name.length > 100) return '管道名称不能超过 100 个字符。';
        if (!c.connectorId) return '请在“管道设置”中选择默认数据源。';
        if (!c.steps.length) return '至少需要 1 个节点。';
        for (var i = 0; i < c.steps.length; i++) {
            var s = c.steps[i];
            if (s.type === 'SQL' && !(s.sql || '').trim()) {
                return '节点“' + (s.name || s.id) + '”是 SQL 步骤，请填写 SQL。';
            }
            if (s.type !== 'SQL' && !(s.refId || '').trim()) {
                return '节点“' + (s.name || s.id) + '”是' + typeMeta(s.type).label + '，请填写引用任务 ID。';
            }
        }
        return null;
    }

    window.etlSavePipeline = function () {
        clearError();
        var c = syncPipelineFormToCurrent();
        if (!c) { showError('请先新建或选择管道'); return; }
        var problem = validateBeforeSave(c);
        if (problem) { showError(problem); switchTab(problem.indexOf('节点') === 0 ? 'node' : 'pipeline'); return; }
        var oldId = c.id || '';
        var params = {
            id: oldId,
            name: c.name,
            description: c.description || '',
            connectorId: c.connectorId,
            connectorName: c.connectorName || '',
            cron: c.cron || '',
            enabled: c.enabled ? 'true' : 'false',
            retryCount: String(c.retryCount || 0),
            notifyOnFail: c.notifyOnFail ? 'true' : 'false',
            steps: JSON.stringify(cleanSteps(c.steps))
        };
        doPoster('/etl-pipeline/save', params, function (res) {
            if (!res || !res.success) {
                showError((res && res.message) || '保存管道失败');
                return;
            }
            var saved = res.data || {};
            var exists = state.pipelines.some(function (p) { return p.id === saved.id; });
            if (exists) {
                state.pipelines = state.pipelines.map(function (p) { return p.id === saved.id ? saved : p; });
            } else {
                state.pipelines.unshift(saved);
            }
            state.current = clone(saved);
            if (!state.current.steps) state.current.steps = [];
            if (oldId !== saved.id) {
                state.positions = normalizePositions(state.current.steps, state.positions);
                savePositions();
            }
            if (state.selectedId && !state.current.steps.some(function (s) { return s.id === state.selectedId; })) {
                state.selectedId = null;
            }
            applyRunResults(state.current);
            refreshAllViews();
            fillPipelineForm();
            loadRuns();
            toast('管道已保存', 'success');
        });
    };

    function setRunning(running) {
        state.loading = running;
        var btn = el('etlRunBtn');
        var rerunBtn = el('etlRerunBtn');
        if (rerunBtn) rerunBtn.disabled = running || !state.current || !state.current.id;
        if (!btn) return;
        btn.disabled = running || !state.current || !state.current.id;
        btn.innerHTML = running
            ? '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> 运行中…'
            : '<i class="fa fa-play" aria-hidden="true"></i> 运行管道';
    }

    window.etlRunCurrent = function () {
        clearError();
        var c = state.current;
        if (!c) return;
        if (!c.id) { showError('请先保存管道，再运行。'); switchTab('pipeline'); return; }
        if (state.loading) return;
        if (!window.confirm('确认运行管道“' + (c.name || c.id) + '”？步骤将按依赖顺序依次执行。')) return;
        setRunning(true);
        doPoster('/etl-pipeline/run', { id: c.id }, function (res) {
            setRunning(false);
            if (!res || !res.success) {
                showError((res && res.message) || '管道运行失败');
                return;
            }
            var p = res.data || {};
            var saved = clone(p);
            state.current = saved;
            if (!state.current.steps) state.current.steps = [];
            state.pipelines = state.pipelines.map(function (x) { return x.id === saved.id ? saved : x; });
            applyRunResults(saved);
            refreshAllViews();
            fillPipelineForm();
            loadRuns();
            switchTab('runs');
            if (p.lastRunStatus === 'SUCCESS') {
                toast('管道运行成功', 'success');
            } else {
                toast('管道运行失败，请查看节点状态与运行历史', 'warning');
            }
        });
    };

    /* ---------------- 单节点重跑（Wave38-B） ---------------- */

    window.etlRerunNode = function () {
        clearError();
        var c = state.current;
        if (!c || !state.selectedId) {
            showError('请先在画布上选择要重跑的节点。');
            switchTab('node');
            return;
        }
        if (!c.id) { showError('请先保存管道，再重跑节点。'); switchTab('pipeline'); return; }
        if (state.loading) return;
        var nodeId = state.selectedId;
        var node = selectedNode();
        var label = node ? (node.name || nodeId) : nodeId;
        if (!window.confirm('确认重跑节点“' + label + '”？仅执行该节点并更新其运行结果。')) return;
        setRunning(true);
        doPoster('/etl-pipeline/rerun-node', { id: c.id, nodeId: nodeId }, function (res) {
            setRunning(false);
            if (!res || !res.success) {
                showError((res && res.message) || '节点重跑失败');
                return;
            }
            var p = res.data || {};
            var saved = clone(p);
            state.current = saved;
            if (!state.current.steps) state.current.steps = [];
            state.pipelines = state.pipelines.map(function (x) { return x.id === saved.id ? saved : x; });
            applyRunResults(saved);
            refreshAllViews();
            loadRuns();
            if (p.lastRunStatus === 'SUCCESS') {
                toast('节点重跑成功', 'success');
            } else {
                toast('节点重跑失败，请查看节点状态与运行历史', 'warning');
            }
        });
    };

    /* ---------------- 导入导出与克隆（Wave37） ---------------- */

    /** 把对象序列化后作为 JSON 文件下载。 */
    function downloadJson(data, fileName) {
        var text = JSON.stringify(data, null, 2);
        var blob = new Blob([text], { type: 'application/json' });
        var url = URL.createObjectURL(blob);
        var a = document.createElement('a');
        a.href = url;
        a.download = fileName;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        URL.revokeObjectURL(url);
    }

    /** 导出当前选中的管道定义，下载为 <管道名>.pipeline.json。 */
    window.etlExportCurrent = function () {
        clearError();
        var c = state.current;
        if (!c || !c.id) {
            window.alert('请先选择管道');
            return;
        }
        doPoster('/etl-pipeline/export', { id: c.id }, function (res) {
            if (!res || !res.success) {
                showError((res && res.message) || '导出管道失败');
                return;
            }
            var name = (c.name || c.id || 'pipeline').replace(/[\/\\:*?"<>|]/g, '_');
            downloadJson(res.data || {}, name + '.pipeline.json');
            toast('管道已导出', 'success');
        });
    };

    /** 触发隐藏的文件选择框，选择 .pipeline.json 后导入。 */
    window.etlImportClick = function () {
        clearError();
        var input = el('etlImportFile');
        if (input) input.click();
    };

    /** 克隆指定管道（列表项传入 id，工具栏可省略则用当前管道）。 */
    window.etlCloneCurrent = function (id) {
        clearError();
        id = id || (state.current && state.current.id);
        if (!id) {
            window.alert('请先选择管道');
            return;
        }
        doPoster('/etl-pipeline/clone', { id: id }, function (res) {
            if (!res || !res.success) {
                showError((res && res.message) || '管道克隆失败');
                return;
            }
            toast('管道已克隆', 'success');
            etlRefresh();
        });
    };

    /* ---------------- 标签页 ---------------- */

    function switchTab(name) {
        var tabs = document.querySelectorAll('.etl-page .etl-tab');
        for (var i = 0; i < tabs.length; i++) {
            var active = tabs[i].getAttribute('data-tab') === name;
            tabs[i].classList.toggle('is-active', active);
            tabs[i].setAttribute('aria-selected', active ? 'true' : 'false');
        }
        var panels = document.querySelectorAll('.etl-page .etl-tab-panel');
        for (var j = 0; j < panels.length; j++) {
            panels[j].classList.toggle('hidden', panels[j].getAttribute('data-panel') !== name);
        }
    }

    /* ---------------- 事件绑定 ---------------- */

    function bindOnce() {
        var page = document.querySelector('.etl-page');
        if (!page) return;

        page.addEventListener('click', function (e) {
            var tab = e.target.closest ? e.target.closest('.etl-tab') : null;
            if (tab) { switchTab(tab.getAttribute('data-tab')); return; }

            var cloneBtn = e.target.closest ? e.target.closest('.etl-clone-btn') : null;
            if (cloneBtn) { etlCloneCurrent(cloneBtn.getAttribute('data-id')); return; }

            var listItem = e.target.closest ? e.target.closest('.etl-list-item') : null;
            if (listItem) { etlSelect(listItem.getAttribute('data-id')); return; }

            var nodeEl = e.target.closest ? e.target.closest('.etl-node') : null;
            if (nodeEl) {
                if (state.suppressClick) { state.suppressClick = false; return; }
                // 拖动结束后的 click 不视为选中
                if (!state.dragMoved) selectNode(nodeEl.getAttribute('data-id'));
                state.dragMoved = false;
            }
        });

        page.addEventListener('keydown', function (e) {
            var nodeEl = e.target.closest ? e.target.closest('.etl-node') : null;
            if (nodeEl && (e.key === 'Enter' || e.key === ' ')) {
                e.preventDefault();
                selectNode(nodeEl.getAttribute('data-id'));
            }
        });

        page.addEventListener('pointerdown', function (e) {
            var nodeEl = e.target.closest ? e.target.closest('.etl-node') : null;
            if (!nodeEl || (e.button !== undefined && e.button !== 0)) return;
            var id = nodeEl.getAttribute('data-id');
            var pos = state.positions[id];
            if (!pos) return;
            state.drag = {
                id: id, el: nodeEl, startX: e.clientX, startY: e.clientY,
                origX: pos.x, origY: pos.y, moved: false
            };
            state.dragMoved = false;
        });

        document.addEventListener('pointermove', function (e) {
            var d = state.drag;
            if (!d) return;
            var dx = e.clientX - d.startX;
            var dy = e.clientY - d.startY;
            if (!d.moved && Math.abs(dx) + Math.abs(dy) < 5) return;
            d.moved = true;
            state.dragMoved = true;
            var x = Math.max(8, d.origX + dx);
            var y = Math.max(8, d.origY + dy);
            state.positions[d.id] = { x: x, y: y };
            d.el.style.left = x + 'px';
            d.el.style.top = y + 'px';
            growCanvasFor(x + NODE_W, y + NODE_H);
            renderEdges();
        });

        document.addEventListener('pointerup', function () {
            var d = state.drag;
            if (!d) return;
            state.drag = null;
            if (d.moved) {
                savePositions();
                state.suppressClick = true;
                setTimeout(function () { state.suppressClick = false; state.dragMoved = false; }, 0);
            }
        });

        // 节点属性输入
        el('etlNodeName').addEventListener('input', function (e) {
            var n = selectedNode(); if (!n) return;
            n.name = e.target.value;
            renderCanvas();
        });
        el('etlNodeType').addEventListener('change', function (e) {
            var n = selectedNode(); if (!n) return;
            n.type = e.target.value;
            if (n.type !== 'SQL') n.sql = n.sql || '';
            updateNodeFieldVisibility();
            renderCanvas();
        });
        el('etlNodeRef').addEventListener('input', function (e) {
            var n = selectedNode(); if (!n) return;
            n.refId = e.target.value;
        });
        el('etlNodeSql').addEventListener('input', function (e) {
            var n = selectedNode(); if (!n) return;
            if (n.type === 'NOTICE') { n.content = e.target.value; } else { n.sql = e.target.value; }
        });
        el('etlNodeRetry').addEventListener('change', function (e) {
            var n = selectedNode(); if (!n) return;
            n.retryCount = parseInt(e.target.value, 10) || 0;
        });
        el('etlNodeTimeout').addEventListener('change', function (e) {
            var n = selectedNode(); if (!n) return;
            n.timeoutSeconds = parseInt(e.target.value, 10) || 0;
        });
        el('etlNodeDeps').addEventListener('change', function (e) {
            if (!e.target || e.target.type !== 'checkbox') return;
            var n = selectedNode(); if (!n) return;
            var vals = [];
            var boxes = el('etlNodeDeps').querySelectorAll('input[type=checkbox]');
            for (var i = 0; i < boxes.length; i++) {
                if (boxes[i].checked) vals.push(boxes[i].value);
            }
            n.dependsOn = vals;
            renderCanvas();
        });

        // 管道设置修改时同步调度说明
        ['etlCron', 'etlEnabled'].forEach(function (id) {
            var input = el(id);
            if (input) input.addEventListener('input', function () {
                if (!state.current) return;
                state.current.cron = el('etlCron').value.trim();
                state.current.enabled = !!el('etlEnabled').checked;
                renderScheduleNote();
            });
            if (input) input.addEventListener('change', function () {
                if (!state.current) return;
                state.current.cron = el('etlCron').value.trim();
                state.current.enabled = !!el('etlEnabled').checked;
                renderScheduleNote();
            });
        });

        // 导入文件选择（Wave37）：读取文本 → 校验 JSON → 调后端导入
        var importFile = el('etlImportFile');
        if (importFile) {
            importFile.addEventListener('change', function () {
                var file = importFile.files && importFile.files[0];
                importFile.value = '';
                if (!file) return;
                var reader = new FileReader();
                reader.onload = function () {
                    var text = String(reader.result || '');
                    try {
                        var parsed = JSON.parse(text);
                        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('not an object');
                    } catch (e) {
                        window.alert('文件不是有效的管道 JSON');
                        return;
                    }
                    doPoster('/etl-pipeline/import', { json: text }, function (res) {
                        if (!res || !res.success) {
                            showError((res && res.message) || '管道导入失败');
                            return;
                        }
                        toast('管道导入成功', 'success');
                        etlRefresh();
                    });
                };
                reader.onerror = function () {
                    window.alert('文件不是有效的管道 JSON');
                };
                reader.readAsText(file);
            });
        }
    }

    function growCanvasFor(right, bottom) {
        var canvas = el('etlCanvas');
        var svg = el('etlEdges');
        if (!canvas || !svg) return;
        var w = Math.max(parseFloat(canvas.style.width) || 0, right + 48, 560);
        var h = Math.max(parseFloat(canvas.style.height) || 0, bottom + 48, 320);
        canvas.style.width = w + 'px';
        canvas.style.height = h + 'px';
        svg.setAttribute('width', w);
        svg.setAttribute('height', h);
        svg.setAttribute('viewBox', '0 0 ' + w + ' ' + h);
    }

    function boot() {
        if (!el('etlCanvas')) return;
        bindOnce();
        renderAllEmpty();
        etlRefresh();
    }

    function renderAllEmpty() {
        state.current = null;
        state.selectedId = null;
        state.results = {};
        refreshAllViews();
        fillPipelineForm();
        renderRuns();
        setRunning(false);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        boot();
    }
})();
