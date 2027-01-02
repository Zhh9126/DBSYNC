/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
/* Wave200：数仓分层管理页——四层定义 + 模型登记/查询/删除（doPoster 调四端点） */
/* Wave208：数据质量区块——绑定管理 + 模型级/全量运行 + 报告历史（定时轮询对接巡检） */
/* Wave222：质量报告趋势与阈值告警——趋势分析 / CSV 导出 / 阈值告警（PASS_RATE_LOW · CONSECUTIVE_FAIL · CONDITION_FAILED · CONDITION_RECOVERED） */
/* Wave209：指标管理区块——指标定义（口径 SQL/维度/派生）+ 编译预览 + 血缘视图 */
/* Wave210：指标查询执行——口径编译取数（连接器/行数限制）+ 结果表 + 查询历史 */
/* Wave211：指标目录与血缘收尾——目录视图（主题域分组/维度索引）+ 执行结果上游血缘标注 */
/* Wave213：SCD2 物化选项——DWD 层拉链物化（SQL 模型 config → 拉链引擎计划/执行 + 执行历史） */
(function () {
    'use strict';

    var currentLayer = '';

    function esc(v) {
        return String(v == null ? '' : v)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function val(id) {
        var el = document.getElementById(id);
        return el ? (el.value || '').trim() : '';
    }

    function growl(msg, type) {
        if (typeof bootGrowl === 'function') {
            bootGrowl(msg, type || 'info');
        }
    }

    /** 四层定义加载 */
    window.whLoadLayers = function () {
        doPoster('/warehouse/layers', {}, function (response) {
            var body = document.getElementById('whLayerBody');
            var sum = document.getElementById('whLayerSummary');
            if (!response || !response.success) {
                if (body) {
                    body.innerHTML = '<tr><td colspan="4" class="text-tertiary">层定义加载失败</td></tr>';
                }
                return;
            }
            var layers = response.data || [];
            var html = '';
            layers.forEach(function (l) {
                html += '<tr>'
                    + '<td><b>' + esc(l.code) + '</b></td>'
                    + '<td>' + esc(l.name) + '</td>'
                    + '<td><code>' + esc(l.tablePrefix) + '</code></td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(l.description) + '</td>'
                    + '</tr>';
            });
            if (body) {
                body.innerHTML = html;
            }
            if (sum) {
                sum.textContent = '（' + layers.length + ' 层）';
            }
        });
    };

    /** 模型登记（save——upsert） */
    window.whSaveModel = function () {
        var p = {
            modelName: val('whModelName'),
            layerCode: val('whLayerCode'),
            tableName: val('whTableName'),
            topic: val('whTopic'),
            description: val('whDescription')
        };
        if (!p.modelName || !p.layerCode || !p.tableName) {
            growl('请填写模型名、层与表名', 'warning');
            return;
        }
        doPoster('/warehouse/models/save', p, function (response) {
            if (response && response.success) {
                growl('模型登记成功：' + p.modelName, 'success');
                window.whLoadModels();
            } else {
                growl('登记失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** 模型目录查询（层过滤 + searchKey） */
    window.whLoadModels = function () {
        var p = {
            searchKey: val('whSearchKey')
        };
        if (currentLayer) {
            p.layerCode = currentLayer;
        }
        doPoster('/warehouse/models/list', p, function (response) {
            var body = document.getElementById('whModelBody');
            var sum = document.getElementById('whModelSummary');
            if (!response || !response.success) {
                if (body) {
                    body.innerHTML = '<tr><td colspan="6" class="text-tertiary">模型目录加载失败</td></tr>';
                }
                return;
            }
            var d = response.data || {};
            var models = d.models || [];
            var html = '';
            models.forEach(function (m) {
                html += '<tr>'
                    + '<td><span class="badge ' + (m.layerCode === 'DWD' ? 'badge-success' : 'badge-outline') + '">' + esc(m.layerCode) + '</span></td>'
                    + '<td>' + esc(m.modelName) + '</td>'
                    + '<td><code>' + esc(m.tableName) + '</code></td>'
                    + '<td class="text-tertiary">' + esc(m.topic) + '</td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(m.description) + '</td>'
                    + '<td><button type="button" class="btn btn-sm btn-default" onclick="window.whRemoveModel(\'' + esc(m.id) + '\', \'' + esc(m.modelName) + '\')"><i class="fa fa-trash"></i></button></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">暂无模型（登记第一个——如 DWD 层拉链表 dwd_user_scd）</td></tr>';
            }
            if (body) {
                body.innerHTML = html;
            }
            if (sum) {
                sum.textContent = '（共 ' + (d.total || 0) + ' 个模型' + (currentLayer ? ' · ' + currentLayer + ' 层' : '') + '）';
            }
            refreshQualityModelOptions(models);
        });
    };

    /** Wave208：质量绑定表单的模型下拉联动（目录加载后刷新） */
    function refreshQualityModelOptions(models) {
        var sel = document.getElementById('whQModelId');
        if (!sel) {
            return;
        }
        var current = sel.value;
        var html = '<option value="">选择模型</option>';
        (models || []).forEach(function (m) {
            html += '<option value="' + esc(m.id) + '">' + esc(m.modelName) + '（' + esc(m.tableName) + '）</option>';
        });
        sel.innerHTML = html;
        if (current) {
            sel.value = current;
        }
    }

    /** 层过滤按钮 */
    window.whFilterLayer = function (layer) {
        currentLayer = layer;
        var btns = document.querySelectorAll('.wh-layer-btn');
        btns.forEach(function (btn) {
            btn.className = 'btn btn-sm ' + (btn.getAttribute('data-layer') === layer ? 'btn-primary' : 'btn-default') + ' wh-layer-btn';
        });
        window.whLoadModels();
    };

    /** 模型删除 */
    window.whRemoveModel = function (id, name) {
        if (!id) {
            return;
        }
        doPoster('/warehouse/models/remove', { id: id }, function (response) {
            if (response && response.success) {
                growl('已删除：' + name, 'success');
                window.whLoadModels();
            } else {
                growl('删除失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave204：SQL 建模编译预览（ref 解析 + 增量展开 + 依赖/环校验） */
    window.whCompileModel = function () {
        var pre = document.getElementById('whCompileResult');
        var modelSql = val('whModelSql');
        var incrementalWhere = val('whIncrementalWhere');
        if (!modelSql) {
            growl('请填写模型 SQL（SELECT + {{ ref(模型名) }} 引用）', 'warning');
            return;
        }
        if (pre) {
            pre.textContent = '编译中…';
        }
        doPoster('/warehouse/sql-model/compile', {
            modelSql: modelSql,
            incrementalWhere: incrementalWhere
        }, function (response) {
            if (!pre) {
                return;
            }
            if (response && response.success) {
                var d = response.data || {};
                var lines = [];
                lines.push('物化策略：' + (d.materialization || 'FULL') + ' ｜ 依赖：' + ((d.refs || []).join(', ') || '无') + ' ｜ 环校验：' + (d.cycleFree ? '通过' : '存在环') + ' ｜ 目录模型：' + (d.registeredModels || 0));
                lines.push('');
                lines.push(d.compiledSql || '');
                pre.textContent = lines.join('\n');
                growl('编译成功（' + (d.materialization || 'FULL') + '）', 'success');
            } else {
                pre.textContent = '编译失败：' + ((response && response.message) || '未知错误');
                growl('编译失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave223：SQL 建模模型登记（模型名/层码/目标表/连接器 + 模型 SQL 编辑区）· Wave227：SCD2 物化选项 */
    window.whSqlModelSave = function () {
        var modelSql = val('whModelSql');
        doPoster('/warehouse/sql-model/model-save', {
            modelName: val('whSqlModelName'),
            layerCode: val('whSqlModelLayer'),
            targetTable: val('whSqlModelTarget'),
            connectorId: val('whSqlModelConnector'),
            materialization: val('whSqlModelMat'),
            keyColumns: val('whSqlModelKeys'),
            scd2Strategy: val('whSqlModelScd2Strategy'),
            modelSql: modelSql
        }, function (response) {
            var pre = document.getElementById('whSqlRunResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = '模型已登记：' + (d.modelName || '') + ' → ' + (d.targetTable || '')
                        + ' · 层 ' + (d.layerCode || '') + ' · 物化 ' + (d.materialization || 'FULL')
                        + (d.materialization === 'SCD2'
                            ? '（主键 ' + ((d.keyColumns || []).join(', ') || '-') + ' · 策略 ' + (d.scd2Strategy || 'auto') + '）'
                            : '')
                        + ' · 依赖：' + ((d.refs || []).join(', ') || '无');
                }
                window.whSqlScheduleLoad();
            } else if (pre) {
                pre.textContent = '模型登记失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave226：列级血缘节点-边 SVG 图示（源左→目标右分层布局——节点 model.column · 边链路箭头） */
    window.whLineageGraph = function () {
        doPoster('/warehouse/sql-model/column-lineage', {}, function (response) {
            var box = document.getElementById('whLineageGraphBox');
            var svg = document.getElementById('whLineageGraphSvg');
            if (!box || !svg) {
                return;
            }
            if (!response || !response.success) {
                box.style.display = 'block';
                svg.innerHTML = '<text x="10" y="20" font-size="12" fill="#d73a49">血缘图示加载失败：'
                    + esc((response && response.message) || '未知错误') + '</text>';
                return;
            }
            var lineages = (response.data || {}).lineages || [];
            // 节点收集（model.column → 层级）与边集合（源 → 目标）
            var nodeLevel = {};
            var nodeSeen = {};
            var edges = [];
            lineages.forEach(function (lg) {
                var model = lg.model || '';
                (lg.columns || []).forEach(function (c) {
                    var tgt = model + '.' + (c.target || '?');
                    nodeSeen[tgt] = true;
                    var srcs = c.sources || [];
                    if (!srcs.length) {
                        nodeLevel[tgt] = Math.max(nodeLevel[tgt] || 0, 1);
                        return;
                    }
                    nodeLevel[tgt] = Math.max(nodeLevel[tgt] || 0, 2);
                    srcs.forEach(function (s) {
                        var src = (s.model || '?') + '.' + (s.column || '?');
                        nodeSeen[src] = true;
                        nodeLevel[src] = Math.min(nodeLevel[src] == null ? 1 : nodeLevel[src], 1);
                        edges.push({ src: src, tgt: tgt });
                    });
                });
            });
            // 物理表节点（非模型名前缀）保持层 0；目标模型列按 ref 链层级
            var models = {};
            lineages.forEach(function (lg) { models[(lg.model || '').toLowerCase()] = true; });
            var nodes = Object.keys(nodeSeen);
            // 深度计算：从边反推（无入边为 0 层）
            var level = {};
            nodes.forEach(function (n) { level[n] = nodeLevel[n] || 0; });
            // 布局：层 → x；节点序 → y
            var byLevel = {};
            nodes.forEach(function (n) {
                var lv = level[n] || 0;
                (byLevel[lv] = byLevel[lv] || []).push(n);
            });
            var x0 = 20, dx = 190, dy = 34, y0 = 24;
            var pos = {};
            Object.keys(byLevel).forEach(function (lv) {
                byLevel[lv].forEach(function (n, i) {
                    pos[n] = { x: x0 + Number(lv) * dx, y: y0 + i * dy };
                });
            });
            var maxLevel = 0;
            nodes.forEach(function (n) { maxLevel = Math.max(maxLevel, level[n] || 0); });
            var rowCount = 0;
            Object.keys(byLevel).forEach(function (lv) { rowCount = Math.max(rowCount, byLevel[lv].length); });
            var w = x0 + (maxLevel + 1) * dx;
            var h = y0 + rowCount * dy + 10;
            svg.setAttribute('width', Math.max(w, 320));
            svg.setAttribute('height', Math.max(h, 60));
            var g = '';
            // 边（箭头线）
            edges.forEach(function (e) {
                var a = pos[e.src];
                var b = pos[e.tgt];
                if (!a || !b) { return; }
                g += '<line x1="' + (a.x + 150) + '" y1="' + (a.y + 5) + '" x2="' + b.x + '" y2="' + (b.y + 5)
                    + '" stroke="#8b949e" stroke-width="1" marker-end="url(#arrowWlg)"/>';
            });
            // 节点（矩形 + 文本）
            nodes.forEach(function (n) {
                var p = pos[n];
                if (!p) { return; }
                var isModel = models[n.split('.')[0].toLowerCase()];
                g += '<rect x="' + p.x + '" y="' + p.y + '" width="150" height="20" rx="4"'
                    + ' fill="' + (isModel ? '#ddf4ff' : '#fff8c5') + '" stroke="#0969da" stroke-width="0.8"/>'
                    + '<text x="' + (p.x + 6) + '" y="' + (p.y + 14) + '" font-size="11" fill="#24292f">' + esc(n) + '</text>';
            });
            svg.innerHTML = '<defs><marker id="arrowWlg" markerWidth="8" markerHeight="8" refX="7" refY="3" orient="auto">'
                + '<path d="M0,0 L7,3 L0,6 z" fill="#8b949e"/></marker></defs>' + g;
            box.style.display = 'block';
        });
    };

    /** Wave224：列级血缘（模型 SQL 启发式列级解析——目标列 → 源列集合） */
    window.whSqlModelLineage = function () {
        doPoster('/warehouse/sql-model/column-lineage', {}, function (response) {
            var body = document.getElementById('whModelBody');
            var sum = document.getElementById('whModelSummary');
            if (!response || !response.success) {
                if (sum) {
                    sum.textContent = '列级血缘查询失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            var lines = [];
            (d.lineages || []).forEach(function (lg) {
                lines.push(lg.summaryLine || (lg.model + ' ' + (lg.columnCount || 0) + ' 列'));
                (lg.columns || []).forEach(function (c) {
                    var srcs = (c.sources || []).map(function (s) {
                        return s.model + '.' + s.column;
                    }).join(' + ');
                    lines.push('  ' + c.target + ' ← ' + (srcs || '?') + (c.star ? '（星号传递）' : ''));
                });
            });
            if (sum) {
                sum.textContent = '列级血缘：模型 ' + (d.total || 0) + ' 个 · 未解析 ' + (d.unresolvedTotal || 0) + ' 项';
            }
            if (body) {
                var html = '';
                lines.forEach(function (line) {
                    html += '<div style="font-size:12px; padding:1px 0; ' + (line.indexOf('  ') === 0 ? 'padding-left:18px;' : '') + '">'
                        + esc(line) + '</div>';
                });
                body.innerHTML = html || '<div class="text-tertiary">暂无登记模型</div>';
            }
        });
    };

    /** Wave225：列级血缘影响分析（源模型/源列 → 受影响下游列·直接/间接·路径链） */
    window.whSqlLineageImpact = function () {
        doPoster('/warehouse/sql-model/column-lineage-impact', {
            sourceModel: val('whLineageSourceModel'),
            sourceColumn: val('whLineageSourceCol')
        }, function (response) {
            var line = document.getElementById('whLineageLine');
            var pre = document.getElementById('whLineageResult');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '影响分析失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = d.summaryLine || ('影响分析 ' + (d.source || ''));
            }
            if (pre) {
                var lines = [d.summaryLine || ''];
                lines.push('血缘图：节点 ' + (d.graphNodeCount || 0) + ' · 边 ' + (d.graphEdgeCount || 0)
                    + ' · 模型 ' + (d.modelCount || 0));
                (d.impacted || []).forEach(function (it) {
                    var p = (it.path || []).join(' → ');
                    lines.push((it.direct ? '[直接] ' : '[间接·' + it.depth + ' 跳] ') + it.node + (p ? '  ' + p : ''));
                });
                if ((d.total || 0) === 0) {
                    lines.push('未找到受影响的下游列');
                }
                pre.textContent = lines.join('\n');
            }
        });
    };

    /** Wave225：保存列级血缘快照（当前登记模型的列级解析结果落盘） */
    window.whSqlLineageSnapshotSave = function () {
        doPoster('/warehouse/sql-model/lineage-snapshot-save', {}, function (response) {
            var line = document.getElementById('whLineageLine');
            var pre = document.getElementById('whLineageResult');
            if (response && response.success) {
                var d = response.data || {};
                if (line) {
                    line.textContent = d.summaryLine || '列级血缘快照已保存';
                }
                if (pre) {
                    pre.textContent = (d.summaryLine || '')
                        + '\n保存时间：' + (d.savedAtText || '—');
                }
            } else if (line) {
                line.textContent = '快照保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave225：列级血缘快照对比（落盘快照 vs 当前登记模型） */
    window.whSqlLineageSnapshot = function () {
        doPoster('/warehouse/sql-model/lineage-snapshot', {}, function (response) {
            var line = document.getElementById('whLineageLine');
            var pre = document.getElementById('whLineageResult');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '快照对比失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            var diff = d.diff || {};
            if (line) {
                line.textContent = d.summaryLine || '血缘快照对比';
            }
            if (pre) {
                var lines = [d.summaryLine || ''];
                lines.push('快照：' + (d.exists ? ('保存于 ' + (d.savedAtText || '—') + ' · ' + (d.snapshotModelCount || 0) + ' 模型')
                    : '尚无快照') + ' · 当前 ' + (d.currentModelCount || 0) + ' 模型');
                (diff.added || []).forEach(function (it) {
                    lines.push('[新增] ' + it.model + ' · ' + (it.columnCount || 0) + ' 列');
                });
                (diff.removed || []).forEach(function (it) {
                    lines.push('[删除] ' + it.model + ' · ' + (it.columnCount || 0) + ' 列');
                });
                (diff.changed || []).forEach(function (it) {
                    lines.push('[变更] ' + it.model + ' · ' + (it.reason || ''));
                });
                if (diff.identical) {
                    lines.push('与基线一致');
                }
                pre.textContent = lines.join('\n');
            }
        });
    };

    /** Wave226：列级血缘图示（节点-边分层布局 SVG 渲染——可选源模型/源列高亮影响链路） */
    window.whSqlLineageGraph = function () {
        doPoster('/warehouse/sql-model/column-lineage-graph', {
            sourceModel: val('whLineageSourceModel'),
            sourceColumn: val('whLineageSourceCol')
        }, function (response) {
            var line = document.getElementById('whLineageLine');
            var box = document.getElementById('whLineageGraphBox');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '血缘图示失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = d.summaryLine || ('列级血缘图示 节点 ' + (d.nodeCount || 0) + ' · 边 ' + (d.edgeCount || 0));
            }
            if (box) {
                box.innerHTML = d.svg ? d.svg
                    : '<div class="text-tertiary" style="font-size:12px;">暂无列级血缘数据（请先登记模型）</div>';
            }
        });
    };

    /** Wave223：SQL 建模模型登记列表 */
    window.whSqlModelList = function () {
        doPoster('/warehouse/sql-model/models', {}, function (response) {
            var pre = document.getElementById('whSqlRunResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['SQL 建模模型（共 ' + (d.total || 0) + ' 个）'];
                (d.models || []).forEach(function (m) {
                    lines.push('· ' + (m.modelName || '') + ' [' + (m.layerCode || '') + ' → ' + (m.targetTable || '')
                        + '] 连接器 ' + (m.connectorId || '') + ' · 物化 ' + (m.materialization || 'FULL')
                        + (m.materialization === 'SCD2'
                            ? '（主键 ' + ((m.keyColumns || []).join(', ') || '-') + ' · 策略 ' + (m.scd2Strategy || 'auto') + '）'
                            : '')
                        + ' · 依赖：' + ((m.refs || []).join(', ') || '无'));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
            } else if (pre) {
                pre.textContent = '模型列表查询失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave223：SQL 建模调度配置保存 */
    window.whSqlSchSave = function () {
        var en = document.getElementById('whSqlSchEnabled');
        doPoster('/warehouse/sql-model/schedule-save', {
            enabled: en ? en.value : 'false',
            intervalMinutes: val('whSqlSchInterval'),
            targetModels: val('whSqlSchTargets')
        }, function (response) {
            var pre = document.getElementById('whSqlRunResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = '调度配置已保存：' + ((response.data || {}).summaryLine || '');
                }
                window.whSqlScheduleLoad();
            } else if (pre) {
                pre.textContent = '调度配置保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave223：立即执行一轮 SQL 建模调度（DAG 拓扑顺序物化） */
    window.whSqlSchRun = function () {
        var pre = document.getElementById('whSqlRunResult');
        if (pre) {
            pre.textContent = '执行中…';
        }
        doPoster('/warehouse/sql-model/run', {}, function (response) {
            if (pre) {
                if (response && response.success) {
                    var d = response.data || {};
                    var lines = [d.summaryLine || ''];
                    (d.items || []).forEach(function (it) {
                        lines.push('#' + (it.modelName || '') + ' [' + (it.status || '') + '] → '
                            + (it.targetTable || '') + ' · ' + (it.materialization || '')
                            + (it.rowCount != null ? ' · 行数 ' + it.rowCount : '')
                            + ' · 耗时 ' + (it.durationMs || 0) + 'ms'
                            + (it.scd2Summary ? ' · ' + it.scd2Summary : '')
                            + (it.error ? ' · ' + it.error : ''));
                    });
                    lines.push(d.scheduleLine || '');
                    pre.textContent = lines.join('\n');
                } else {
                    pre.textContent = '调度执行失败：' + ((response && response.message) || '未知错误');
                }
            }
            window.whSqlScheduleLoad();
        });
    };

    /** Wave223：SQL 建模调度轮次历史 */
    window.whSqlSchRuns = function () {
        doPoster('/warehouse/sql-model/schedule-runs', { limit: 10 }, function (response) {
            var pre = document.getElementById('whSqlRunResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['调度轮次历史（显示 ' + (d.returned || 0) + ' / 共 ' + (d.total || 0) + ' 轮）'];
                (d.rounds || []).forEach(function (r) {
                    lines.push('第 ' + (r.roundNo || '-') + ' 轮 ' + fmtTime(r.runAt) + ' · ' + (r.trigger || '')
                        + ' · ' + (r.summaryLine || ''));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
            } else if (pre) {
                pre.textContent = '轮次历史查询失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave238：SQL 建模执行计划预览（dry-run——DAG 拓扑行 + 逐模型编译/物化语句 + SCD2 策略预测） */
    window.whSqlPlanPreview = function () {
        var line = document.getElementById('whSqlPlanLine');
        var pre = document.getElementById('whSqlPlanResult');
        if (line) {
            line.textContent = '执行计划预览中…';
        }
        if (pre) {
            pre.textContent = '执行计划预览中…';
        }
        doPoster('/warehouse/sql-model/plan-preview', {
            targetModels: val('whSqlSchTargets'),
            probe: 'true'
        }, function (response) {
            if (response && response.success) {
                var d = response.data || {};
                var lines = [d.summaryLine || ''];
                (d.dagLines || []).forEach(function (l) {
                    lines.push(l);
                });
                lines.push('');
                (d.models || []).forEach(function (m) {
                    lines.push(m.line || ('#' + (m.order || '') + ' ' + (m.modelName || '')));
                    (m.previewStatements || []).forEach(function (s) {
                        lines.push('    ' + s);
                    });
                    if (m.strategyNote) {
                        lines.push('    提示：' + m.strategyNote);
                    }
                });
                (d.notes || []).forEach(function (n) {
                    lines.push('提示：' + n);
                });
                if (line) {
                    line.textContent = d.summaryLine || '';
                }
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
                growl('执行计划预览完成（' + (d.total || 0) + ' 模型）', 'success');
            } else {
                var msg = '执行计划预览失败：' + ((response && response.message) || '未知错误');
                if (line) {
                    line.textContent = msg;
                }
                if (pre) {
                    pre.textContent = msg;
                }
                growl(msg, 'danger');
            }
        });
    };

    /** Wave223：SQL 建模调度状态加载（播报行） */
    window.whSqlScheduleLoad = function () {
        doPoster('/warehouse/sql-model/schedule', {}, function (response) {
            var line = document.getElementById('whSqlScheduleLine');
            if (!line) {
                return;
            }
            if (response && response.success) {
                line.textContent = (response.data || {}).summaryLine || '';
            } else {
                line.textContent = 'SQL 建模调度状态加载失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave208：规则模板下拉加载 */
    window.whLoadQualityTemplates = function () {
        doPoster('/warehouse/quality/templates', {}, function (response) {
            var sel = document.getElementById('whQRuleCode');
            if (!sel) {
                return;
            }
            if (!response || !response.success) {
                sel.innerHTML = '<option value="">规则模板加载失败</option>';
                return;
            }
            var templates = response.data || [];
            var html = '<option value="">选择规则</option>';
            templates.forEach(function (t) {
                html += '<option value="' + esc(t.code) + '">' + esc(t.name) + '（' + esc(t.code) + '）</option>';
            });
            sel.innerHTML = html;
        });
    };

    /** Wave208：质量绑定登记（含连接信息——定时执行回退源） */
    window.whSaveQualityBinding = function () {
        var p = {
            modelId: val('whQModelId'),
            ruleCode: val('whQRuleCode'),
            column: val('whQColumn'),
            threshold: val('whQThreshold'),
            enumValues: val('whQEnumValues'),
            baseline: val('whQBaseline'),
            regexPattern: val('whQRegexPattern'),
            minValue: val('whQMinValue'),
            maxValue: val('whQMaxValue'),
            distinctRange: val('whQDistinctRange'),
            connectorId: val('whQConnectorId'),
            database: val('whQDatabase'),
            schema: val('whQSchema')
        };
        if (!p.modelId || !p.ruleCode) {
            growl('请选择模型与规则', 'warning');
            return;
        }
        doPoster('/warehouse/quality/bindings/save', p, function (response) {
            if (response && response.success) {
                growl('质量规则绑定成功', 'success');
                window.whLoadQualityBindings();
            } else {
                growl('绑定失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave208：质量绑定列表 */
    window.whLoadQualityBindings = function () {
        doPoster('/warehouse/quality/bindings', {}, function (response) {
            var body = document.getElementById('whQualityBindingBody');
            var sum = document.getElementById('whQualitySummary');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">绑定加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var bindings = d.bindings || [];
            var html = '';
            bindings.forEach(function (b) {
                var detail = b.threshold || '';
                if (b.ruleCode === 'FRESHNESS' && b.threshold) {
                    detail += ' h';
                }
                if (b.enumValues) {
                    detail += (detail ? ' · ' : '') + '枚举 ' + b.enumValues;
                }
                if (b.baseline) {
                    detail += (detail ? ' · ' : '') + '基线 ' + b.baseline;
                }
                if (b.regexPattern) {
                    detail += (detail ? ' · ' : '') + '正则 ' + b.regexPattern;
                }
                if (b.minValue || b.maxValue) {
                    detail += (detail ? ' · ' : '') + '范围 [' + (b.minValue || '') + ', ' + (b.maxValue || '') + ']';
                }
                if (b.distinctRange) {
                    detail += (detail ? ' · ' : '') + '去重范围 ' + b.distinctRange;
                }
                html += '<tr>'
                    + '<td>' + esc(b.modelName) + '</td>'
                    + '<td><code>' + esc(b.ruleCode) + '</code></td>'
                    + '<td>' + esc(b.column) + '</td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(detail || '—') + '</td>'
                    + '<td><code>' + esc(b.connectorId) + '</code>' + (b.database ? '·' + esc(b.database) : '') + (b.schema ? '·' + esc(b.schema) : '') + '</td>'
                    + '<td>'
                    + '<button type="button" class="btn btn-sm btn-default" title="模型级运行" onclick="window.whRunQualityForModel(\'' + esc(b.modelId) + '\')"><i class="fa fa-play"></i></button> '
                    + '<button type="button" class="btn btn-sm btn-default" title="删除绑定" onclick="window.whRemoveQualityBinding(\'' + esc(b.id) + '\')"><i class="fa fa-trash"></i></button>'
                    + '</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">暂无质量绑定（绑定规则后每 30 分钟自动轮询——连接器 ID 存入绑定以支持无人值守）</td></tr>';
            }
            body.innerHTML = html;
            if (sum) {
                sum.textContent = bindings.length
                    ? '（已绑定 ' + bindings.length + ' 条 · 定时轮询每 30 分钟（warehouse.quality.fixedDelayMs 可配））'
                    : '绑定规则后每 30 分钟自动执行（warehouse.quality.fixedDelayMs 可配）';
            }
        });
    };

    /** Wave208：质量绑定删除 */
    window.whRemoveQualityBinding = function (id) {
        if (!id) {
            return;
        }
        doPoster('/warehouse/quality/bindings/remove', { id: id }, function (response) {
            if (response && response.success) {
                growl('已删除绑定', 'success');
                window.whLoadQualityBindings();
            } else {
                growl('删除失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave208：模型级质量运行（连接信息按绑定回退） */
    window.whRunQualityForModel = function (modelId) {
        if (!modelId) {
            return;
        }
        setQualityRunResult('模型级质量检查运行中…');
        doPoster('/warehouse/quality/bindings/run', { modelId: modelId }, function (response) {
            renderQualityRun('模型级', response);
        });
    };

    /** Wave208：全量质量轮询（手动触发——与定时调度同路径） */
    window.whRunQualityAll = function () {
        setQualityRunResult('全量质量轮询运行中…');
        doPoster('/warehouse/quality/reports/run', {}, function (response) {
            renderQualityRun('全量', response);
            window.whLoadQualityReports();
        });
    };

    /** Wave208：质量报告历史 */
    window.whLoadQualityReports = function () {
        doPoster('/warehouse/quality/reports', { limit: 20 }, function (response) {
            var body = document.getElementById('whQualityReportBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">报告历史加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var rounds = d.rounds || [];
            var html = '';
            rounds.forEach(function (r) {
                html += '<tr>'
                    + '<td>' + esc(fmtTime(r.runAt)) + '</td>'
                    + '<td>' + esc(r.modelCount) + '</td>'
                    + '<td>' + esc(r.checkCount) + '</td>'
                    + '<td>' + esc(r.passCount) + '</td>'
                    + '<td>' + esc(r.failCount) + '</td>'
                    + '<td><span class="badge ' + (r.allPass ? 'badge-success' : 'badge-danger') + '">' + (r.allPass ? 'PASS' : 'FAIL') + '</span></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">尚无报告（绑定规则后等待定时轮询或点「全量运行」）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    /** Wave227：质量通知联动配置查询（只读——开关/冷却/通知数/未读/webhook） */
    window.whQualityNotifyLoad = function () {
        var line = document.getElementById('whQualityNotifyLine');
        if (!line) {
            return;
        }
        doPoster('/warehouse/quality/reports/notify-config', {}, function (response) {
            if (!response || !response.success) {
                line.textContent = '通知配置查询失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var wh = d.webhook || {};
            line.textContent = '质量通知联动 ' + (d.enabled ? '启用' : '停用')
                + ' · 冷却 ' + (d.cooldownRounds == null ? 3 : d.cooldownRounds) + ' 轮'
                + ' · 通知 ' + (d.notifyCount || 0) + ' 条 · 未读 ' + (d.unread || 0)
                + ' · webhook ' + (wh.configured ? (wh.enabled === false ? '已配置（停用）' : '已配置') : '未配置');
        });
    };

    /** Wave240：质量看板聚合（趋势/告警箱/通知联动/规则绑定四块一屏总览 + 综合状态） */
    window.whQualityDashboard = function () {
        var line = document.getElementById('whQualityDashboardLine');
        if (line) {
            line.textContent = '质量看板聚合中…';
        }
        doPoster('/warehouse/quality/reports/dashboard', {}, function (response) {
            var line2 = document.getElementById('whQualityDashboardLine');
            var box = document.getElementById('whQualityDashboardBox');
            if (!response || !response.success) {
                var msg = '质量看板加载失败：' + ((response && response.message) || '未知错误');
                if (line2) {
                    line2.textContent = msg;
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            var trend = d.trend || {};
            var alerts = d.alerts || {};
            var notify = d.notify || {};
            var bindings = d.bindings || {};
            var pctText = function (v) {
                return (v == null || isNaN(Number(v))) ? '—' : Number(v).toFixed(1) + '%';
            };
            if (line2) {
                line2.textContent = (d.summaryLine || '') + ' · 状态 ' + (d.status || 'UNKNOWN');
            }
            if (box) {
                var byRule = bindings.byRuleCode || {};
                var ruleParts = [];
                Object.keys(byRule).forEach(function (k) {
                    ruleParts.push(k + ' ' + byRule[k]);
                });
                box.innerHTML = '<table class="table" style="margin:0;">'
                    + '<thead><tr><th>看板块</th><th>摘要</th></tr></thead><tbody>'
                    + '<tr><td>趋势</td><td>' + esc((trend.direction || '—') + ' · 均 ' + pctText(trend.averagePassRate)
                        + ' · 最近 ' + pctText(trend.latestPassRate) + ' · 点 ' + (trend.pointCount || 0)
                        + ' · 连续失败 ' + (trend.consecutiveFail || 0) + ' 轮 · 阈值 ' + pctText(d.passRateThreshold)) + '</td></tr>'
                    + '<tr><td>告警箱</td><td>' + esc('共 ' + (alerts.total || 0) + ' 条 · 未读 ' + (alerts.unread || 0)
                        + (alerts.latestType ? (' · 最近 ' + alerts.latestType + ' [' + (alerts.latestLevel || '—') + ']') : '')) + '</td></tr>'
                    + '<tr><td>通知联动</td><td>' + esc((notify.enabled ? '已启用' : '未启用')
                        + ' · 冷却 ' + (notify.cooldownRounds == null ? 0 : notify.cooldownRounds) + ' 轮 · 通知 ' + (notify.notifyCount || 0)
                        + ' 条 · 未读 ' + (notify.unread || 0) + ' · webhook '
                        + (notify.webhookConfigured ? (notify.webhookEnabled ? '已配置' : '已配置（停用）') : '未配置')) + '</td></tr>'
                    + '<tr><td>规则绑定</td><td>' + esc('共 ' + (bindings.total || 0) + ' 条 · 模型 ' + (bindings.modelCount || 0) + ' 个'
                        + (ruleParts.length ? ' · ' + ruleParts.join(' / ') : '')) + '</td></tr>'
                    + '</tbody></table>';
                // Wave241：内嵌整体通过率趋势 SVG（一屏图 + 摘要）
                if (d.trendSvg) {
                    box.innerHTML += '<div style="margin-top:8px; text-align:center;">' + d.trendSvg + '</div>';
                }
                // Wave243：内嵌规则维度趋势图（看板一屏双图）
                if (d.ruleTrendSvg) {
                    box.innerHTML += '<div style="margin-top:8px; text-align:center;">' + d.ruleTrendSvg + '</div>';
                }
            }
            growl(d.summaryLine || '质量看板已加载', 'success');
        });
    };

    /** Wave227：质量通知联动配置（开关/冷却——弹 prompt 简易输入） */
    window.whQualityNotifyConfig = function () {
        var enabled = confirm('启用质量通知联动？（确定=启用 · 取消=停用）');
        var cooldown = prompt('冷却轮数（同类型告警间隔轮数·0~20·缺省 3）', '3');
        var line = document.getElementById('whQualityNotifyLine');
        doPoster('/warehouse/quality/reports/notify-save', {
            enabled: String(enabled),
            cooldownRounds: cooldown || '3'
        }, function (response) {
            if (response && response.success) {
                var d = response.data || {};
                if (line) {
                    line.textContent = '质量通知联动已保存：' + (d.enabled ? '启用' : '停用')
                        + ' · 冷却 ' + (d.cooldownRounds == null ? 3 : d.cooldownRounds) + ' 轮'
                        + ' · 通知 ' + (d.notifyCount || 0) + ' 条 · 未读 ' + (d.unread || 0);
                }
            } else if (line) {
                line.textContent = '通知配置保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave227：质量通知历史（新 → 旧 + 未读） */
    window.whQualityNotifyHistory = function () {
        doPoster('/warehouse/quality/reports/notify-history', { limit: 20 }, function (response) {
            var line = document.getElementById('whQualityNotifyLine');
            if (!line) {
                return;
            }
            if (!response || !response.success) {
                line.textContent = '通知历史查询失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var lines = ['质量通知 ' + (d.total || 0) + ' 条 · 未读 ' + (d.unread || 0)];
            (d.notifications || []).forEach(function (n) {
                lines.push('  [' + (n.qualityType || '') + ' · ' + (n.level || '') + '] ' + (n.message || ''));
            });
            line.textContent = lines.join('\n');
        });
    };

    /** Wave227：质量通知标记已读 */
    window.whQualityNotifyRead = function () {
        doPoster('/warehouse/quality/reports/notify-mark-read', {}, function (response) {
            var line = document.getElementById('whQualityNotifyLine');
            if (response && response.success) {
                if (line) {
                    line.textContent = '质量通知已全部标记已读：未读 ' + (response.data.unread || 0);
                }
            } else if (line) {
                line.textContent = '通知标记已读失败：' + ((response && response.message) || '未知错误');
            }
        });
    };
    /** Wave222：质量报告趋势分析（窗口空则取落盘配置——播报行 + 趋势点列表） */
    window.whQualityTrendLoad = function () {
        var line = document.getElementById('whQualityTrendLine');
        doPoster('/warehouse/quality/reports/trend', { window: val('whQTrendWindow') }, function (response) {
            if (!line) {
                return;
            }
            if (!response || !response.success) {
                line.textContent = '趋势分析失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var a = d.analysis || {};
            var lines = [a.summaryLine || '趋势 尚无报告'];
            var points = a.points || [];
            points.forEach(function (p) {
                lines.push('  · ' + fmtTime(p.runAt) + '：通过率 ' + p.passRate + '%（检查 ' + p.checkCount
                    + ' · 通过 ' + p.passCount + ' · 失败 ' + p.failCount + '）· ' + (p.allPass ? 'PASS' : 'FAIL'));
            });
            line.textContent = lines.join('\n');
        });
    };

    /** Wave222：质量阈值告警配置加载（输入框回填 + 告警箱摘要播报行） */
    window.whQualityAlertConfigLoad = function () {
        doPoster('/warehouse/quality/reports/alert-config', {}, function (response) {
            var line = document.getElementById('whQualityAlertLine');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '告警配置加载失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            var cfg = d.config || {};
            var th = document.getElementById('whQPassRateThreshold');
            var cf = document.getElementById('whQConsecutiveFail');
            var tw = document.getElementById('whQTrendWindow');
            if (th && document.activeElement !== th) {
                th.value = cfg.passRateThreshold == null ? '' : cfg.passRateThreshold;
            }
            if (cf && document.activeElement !== cf) {
                cf.value = cfg.consecutiveFailThreshold == null ? '' : cfg.consecutiveFailThreshold;
            }
            if (tw && document.activeElement !== tw) {
                tw.value = cfg.window == null ? '' : cfg.window;
            }
            if (line) {
                line.textContent = d.summaryLine || '尚无质量告警';
            }
        });
    };

    /** Wave222：质量阈值告警列表 */
    window.whQualityAlertLoad = function () {
        doPoster('/warehouse/quality/reports/alerts', { limit: 20 }, function (response) {
            var body = document.getElementById('whQualityAlertBody');
            var line = document.getElementById('whQualityAlertLine');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">告警列表加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var alerts = d.alerts || [];
            var html = '';
            alerts.forEach(function (a) {
                var badge = a.level === 'CRITICAL' ? 'badge-danger' : (a.level === 'WARN' ? 'badge-warning' : 'badge-info');
                html += '<tr>'
                    + '<td>' + esc(fmtTime(a.notifyAt || a.runAt)) + '</td>'
                    + '<td>' + esc(a.type) + '</td>'
                    + '<td><span class="badge ' + badge + '">' + esc(a.level) + '</span></td>'
                    + '<td>' + esc(a.passRate) + '</td>'
                    + '<td>' + esc(a.consecutiveFail) + '</td>'
                    + '<td>' + esc(a.message) + '</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">尚无质量告警（通过率与连续失败均在阈值范围内）</td></tr>';
            }
            body.innerHTML = html;
            if (line) {
                line.textContent = d.summaryLine || ('告警 ' + (d.total || 0) + ' 条 · 未读 ' + (d.unread || 0));
            }
        });
    };

    /** Wave222：保存质量阈值告警配置 */
    window.whQualityAlertSave = function () {
        var p = {
            passRateThreshold: val('whQPassRateThreshold'),
            consecutiveFailThreshold: val('whQConsecutiveFail'),
            window: val('whQTrendWindow')
        };
        doPoster('/warehouse/quality/reports/alert-save', p, function (response) {
            if (response && response.success) {
                growl('质量阈值已保存', 'success');
                window.whQualityAlertConfigLoad();
                window.whQualityAlertLoad();
                window.whQualityTrendLoad();
            } else {
                growl('保存失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave222：标记质量告警全部已读 */
    window.whQualityAlertRead = function () {
        doPoster('/warehouse/quality/reports/alerts/mark-read', {}, function (response) {
            if (response && response.success) {
                growl('质量告警已标记已读', 'success');
                window.whQualityAlertLoad();
            } else {
                growl('标记已读失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave222：导出质量报告趋势 CSV */
    window.whQualityExport = function () {
        doPoster('/warehouse/quality/reports/export', {}, function (response) {
            var pre = document.getElementById('whQualityExportResult');
            if (!response || !response.success) {
                if (pre) {
                    pre.textContent = '导出失败：' + ((response && response.message) || '未知错误');
                }
                growl('质量报告导出失败：' + ((response && response.message) || '未知错误'), 'danger');
                return;
            }
            var d = response.data || {};
            if (pre) {
                pre.textContent = '文件 ' + (d.fileName || '') + ' · ' + (d.rowCount || 0) + ' 行\n' + (d.csv || '');
            }
            growl('质量报告已导出（' + (d.rowCount || 0) + ' 行）', 'success');
        });
    };


    /** Wave234：规则维度趋势（按 ruleCode 聚合——表格渲染，问题规则优先） */
    window.whQualityRuleTrendLoad = function () {
        var line = document.getElementById('whQualityRuleTrendLine');
        var body = document.getElementById('whQualityRuleTrendBody');
        doPoster('/warehouse/quality/reports/rule-trend', {
            ruleCode: val('whQRuleTrendCode'),
            window: val('whQTrendWindow')
        }, function (response) {
            if (!line || !body) {
                return;
            }
            if (!response || !response.success) {
                line.textContent = '规则趋势查询失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            line.textContent = d.summaryLine || '规则趋势 尚无报告';
            var rules = d.rules || [];
            if (!rules.length) {
                body.innerHTML = '<tr><td colspan="9" class="text-tertiary">窗口内无规则检查数据</td></tr>';
                return;
            }
            var rows = [];
            rules.forEach(function (r) {
                rows.push('<tr><td>' + esc(r.ruleCode) + '</td><td>' + (r.roundCount || 0) + '</td><td>'
                    + (r.checkCount || 0) + '</td><td>' + (r.passCount || 0) + '</td><td>' + (r.failCount || 0)
                    + '</td><td>' + (r.passRate || 0) + '%</td><td>' + (r.consecutiveFail || 0) + '</td><td>'
                    + (r.latestConclusion || '-') + '</td><td>' + fmtTime(r.lastAt) + '</td></tr>');
            });
            body.innerHTML = rows.join('');
        });
    };

    /** Wave234：规则维度趋势 CSV 导出（结果区展示 CSV 文本——每规则一行） */
    window.whQualityRuleExport = function () {
        doPoster('/warehouse/quality/reports/rule-export', {}, function (response) {
            var pre = document.getElementById('whQualityExportResult');
            if (!response || !response.success) {
                if (pre) {
                    pre.textContent = '导出失败：' + ((response && response.message) || '未知错误');
                }
                growl('规则趋势导出失败：' + ((response && response.message) || '未知错误'), 'danger');
                return;
            }
            var d = response.data || {};
            if (pre) {
                pre.textContent = '文件 ' + (d.fileName || '') + ' · ' + (d.rowCount || 0) + ' 行（窗口 '
                    + (d.window || 0) + ' 轮）\n' + (d.csv || '');
            }
            growl('规则趋势已导出（' + (d.rowCount || 0) + ' 个规则）', 'success');
        });
    };

    /** Wave239：规则维度趋势 SVG 折线图（服务端纯函数生成——离线可用，直接内嵌容器） */
    window.whQualityRuleTrendChart = function () {
        var box = document.getElementById('whQualityRuleChartBox');
        if (box) {
            box.textContent = '规则趋势图生成中…';
        }
        doPoster('/warehouse/quality/reports/rule-trend-svg', {
            ruleCode: val('whQRuleTrendCode'),
            window: val('whQTrendWindow')
        }, function (response) {
            var box2 = document.getElementById('whQualityRuleChartBox');
            if (!box2) {
                return;
            }
            if (!response || !response.success) {
                var msg = '规则趋势图生成失败：' + ((response && response.message) || '未知错误');
                box2.textContent = msg;
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            box2.innerHTML = (d.svg || '') + '<div class="text-tertiary" style="font-size:12px; padding:4px;">'
                + esc(d.summaryLine || '') + '</div>';
            growl(d.summaryLine || '规则趋势图已生成', 'success');
        });
    };

    /** Wave239：整体通过率趋势 SVG 折线图（服务端纯函数生成——含阈值虚线） */
    window.whQualityTrendChart = function () {
        var box = document.getElementById('whQualityTrendChartBox');
        if (box) {
            box.textContent = '通过率趋势图生成中…';
        }
        doPoster('/warehouse/quality/reports/trend-svg', {
            window: val('whQTrendWindow')
        }, function (response) {
            var box2 = document.getElementById('whQualityTrendChartBox');
            if (!box2) {
                return;
            }
            if (!response || !response.success) {
                var msg = '通过率趋势图生成失败：' + ((response && response.message) || '未知错误');
                box2.textContent = msg;
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            box2.innerHTML = (d.svg || '') + '<div class="text-tertiary" style="font-size:12px; padding:4px;">'
                + esc(d.summaryLine || '') + '</div>';
            growl(d.summaryLine || '通过率趋势图已生成', 'success');
        });
    };

    function setQualityRunResult(text) {
        var pre = document.getElementById('whQualityRunResult');
        if (pre) {
            pre.textContent = text;
        }
    }

    function renderQualityRun(kind, response) {
        var pre = document.getElementById('whQualityRunResult');
        if (!pre) {
            return;
        }
        if (!response || !response.success) {
            pre.textContent = kind + '运行失败：' + ((response && response.message) || '未知错误');
            growl(kind + '运行失败：' + ((response && response.message) || '未知错误'), 'danger');
            return;
        }
        var d = response.data || {};
        var lines = [];
        lines.push(kind + '质量轮询：模型 ' + (d.modelCount || 0) + ' 个 · 检查 ' + (d.checkCount || 0)
            + ' 条 · 通过 ' + (d.passCount || 0) + ' · 失败 ' + (d.failCount || 0)
            + ' · 结论 ' + (d.allPass ? 'PASS' : 'FAIL') + ' · 耗时 ' + (d.durationMs || 0) + 'ms');
        var models = d.models || [];
        models.forEach(function (m) {
            lines.push('  · ' + (m.modelName || m.modelId) + '：检查 ' + (m.checkCount || 0)
                + ' · 通过 ' + (m.passCount || 0) + ' · 失败 ' + (m.failCount || 0)
                + (m.error ? ' · [错误] ' + m.error : ' · ' + (m.allPass ? 'PASS' : 'FAIL')));
        });
        pre.textContent = lines.join('\n');
        growl(kind + '质量轮询完成（' + (d.allPass ? 'PASS' : 'FAIL') + '）', d.allPass ? 'success' : 'warning');
    }

    /** Wave209：指标保存（upsert——同名更新） */
    window.whSaveMetric = function () {
        var p = {
            metricName: val('whMetricName'),
            metricType: val('whMetricType') || 'ATOMIC',
            calibreSql: val('whMetricSql'),
            dimensions: val('whMetricDimensions'),
            domain: val('whMetricDomain'),
            unit: val('whMetricUnit'),
            sourceModel: val('whMetricSourceModel'),
            description: val('whMetricDesc')
        };
        if (!p.metricName || !p.calibreSql) {
            growl('请填写指标名与口径 SQL', 'warning');
            return;
        }
        doPoster('/warehouse/metrics/save', p, function (response) {
            if (response && response.success) {
                growl('指标保存成功：' + p.metricName, 'success');
                window.whLoadMetrics();
                window.whLoadMetricLineage();
            } else {
                growl('保存失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave209：指标目录（类型/维度/汇总） */
    window.whLoadMetrics = function () {
        doPoster('/warehouse/metrics/list', {}, function (response) {
            var body = document.getElementById('whMetricBody');
            var sum = document.getElementById('whMetricSummary');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">指标目录加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var metrics = d.metrics || [];
            var html = '';
            metrics.forEach(function (m) {
                var dims = m.dimensions || [];
                html += '<tr>'
                    + '<td><b>' + esc(m.metricName) + '</b>' + (m.domain ? ' <span class="text-tertiary" style="font-size:12px;">' + esc(m.domain) + '</span>' : '') + '</td>'
                    + '<td><span class="badge ' + (m.metricType === 'DERIVED' ? 'badge-outline' : 'badge-success') + '">' + esc(m.metricType) + '</span></td>'
                    + '<td class="text-tertiary">' + esc(dims.join(' / ')) + '</td>'
                    + '<td class="text-tertiary">' + esc(m.unit) + '</td>'
                    + '<td><code style="font-size:11px;">' + esc(m.calibreSql) + '</code></td>'
                    + '<td><button type="button" class="btn btn-sm btn-default" title="删除指标" onclick="window.whRemoveMetric(\'' + esc(m.id) + '\', \'' + esc(m.metricName) + '\')"><i class="fa fa-trash"></i></button></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">暂无指标（上方定义第一个——如原子指标 用户数）</td></tr>';
            }
            body.innerHTML = html;
            if (sum) {
                sum.textContent = '（共 ' + (d.total || 0) + ' 个指标 · 原子 ' + (d.atomicCount || 0)
                    + ' · 派生 ' + (d.derivedCount || 0)
                    + ((d.dimensions && d.dimensions.length) ? ' · 维度 ' + d.dimensions.join('/') : '') + '）';
            }
            refreshMetricExecOptions(metrics);
        });
    };

    /** Wave210：指标查询执行下拉联动（已登记指标——保留当前选择） */
    function refreshMetricExecOptions(metrics) {
        var sel = document.getElementById('whMetricExecName');
        if (!sel) {
            return;
        }
        var current = sel.value || '';
        var html = '<option value="">请选择指标</option>';
        (metrics || []).forEach(function (m) {
            html += '<option value="' + esc(m.metricName) + '">' + esc(m.metricName)
                + '（' + esc(m.metricType || '') + '）</option>';
        });
        sel.innerHTML = html;
        if (current) {
            sel.value = current;
        }
        if (!sel.value && metrics && metrics.length === 1) {
            sel.value = metrics[0].metricName;
        }
    }

    /** Wave210：指标查询执行（口径编译 → 目标库只读取数 → 结果表 + 历史刷新） */
    window.whExecMetric = function () {
        var p = {
            metricName: val('whMetricExecName'),
            connectorId: val('whMetricExecConnector'),
            schema: val('whMetricExecSchema'),
            limit: val('whMetricExecLimit')
        };
        if (!p.metricName || !p.connectorId) {
            growl('请选择指标并填写连接器 ID', 'warning');
            return;
        }
        setMetricExecSummary('执行中…');
        doPoster('/warehouse/metrics/execute', p, function (response) {
            if (!response || !response.success) {
                var msg = '执行失败：' + ((response && response.message) || '未知错误');
                setMetricExecSummary(msg);
                growl(msg, 'danger');
                return;
            }
            renderMetricResult(response.data || {});
            window.whLoadMetricHistory();
        });
    };

    /** Wave210：指标查询结果渲染（摘要 + 动态列结果表） */
    function renderMetricResult(d) {
        var lines = [];
        lines.push('指标：' + (d.metricName || '') + ' [' + (d.metricType || '') + ']'
            + ' · 连接器 ' + (d.connectorId || '')
            + ' · 返回 ' + (d.rowCount || 0) + ' 行'
            + (d.truncated ? '（已截断——达到限制 ' + (d.limit || 0) + '）' : '')
            + ' · 耗时 ' + (d.durationMs || 0) + 'ms');
        if (d.upstream && d.upstream.length) {
            lines.push('上游血缘：' + d.upstream.join(' → ') + '（共 ' + (d.upstreamCount || d.upstream.length) + ' 个）');
        } else {
            lines.push('上游血缘：无（原子指标）');
        }
        lines.push('执行 SQL：');
        lines.push(d.executedSql || '');
        setMetricExecSummary(lines.join('\n'));
        var head = document.getElementById('whMetricResultHead');
        var body = document.getElementById('whMetricResultBody');
        var cols = d.columns || [];
        var rows = d.rows || [];
        if (head) {
            var th = '<tr>';
            cols.forEach(function (c) {
                th += '<th>' + esc(c) + '</th>';
            });
            th += '</tr>';
            head.innerHTML = th;
        }
        if (body) {
            if (!rows.length) {
                body.innerHTML = '<tr><td colspan="' + Math.max(cols.length, 1) + '" class="text-tertiary">查询返回 0 行</td></tr>';
            } else {
                var html = '';
                rows.forEach(function (row) {
                    html += '<tr>';
                    cols.forEach(function (c) {
                        var v = row[c];
                        html += '<td>' + (v == null ? '<span class="text-tertiary">NULL</span>' : esc(v)) + '</td>';
                    });
                    html += '</tr>';
                });
                body.innerHTML = html;
            }
        }
    }

    /** Wave210：指标查询历史（新 → 旧） */
    window.whLoadMetricHistory = function () {
        doPoster('/warehouse/metrics/history', {}, function (response) {
            var body = document.getElementById('whMetricHistoryBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">查询历史加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var runs = d.runs || [];
            var html = '';
            runs.forEach(function (r) {
                html += '<tr>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(fmtTime(r.executedAt)) + '</td>'
                    + '<td><b>' + esc(r.metricName) + '</b> <span class="text-tertiary" style="font-size:12px;">' + esc(r.metricType || '') + '</span></td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(r.connectorId) + '</td>'
                    + '<td>' + esc(r.rowCount == null ? 0 : r.rowCount) + '</td>'
                    + '<td class="text-tertiary">' + esc(r.durationMs == null ? 0 : r.durationMs) + 'ms</td>'
                    + '<td>' + (r.truncated ? '<span class="badge badge-outline">是</span>' : '否') + '</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">暂无查询历史（上方选择指标与连接器后执行查询）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    function setMetricExecSummary(text) {
        var pre = document.getElementById('whMetricExecSummary');
        if (pre) {
            pre.textContent = text;
        }
    }

    /** Wave209：指标删除 */
    window.whRemoveMetric = function (id, name) {
        if (!id) {
            return;
        }
        doPoster('/warehouse/metrics/remove', { id: id }, function (response) {
            if (response && response.success) {
                growl('已删除指标：' + name, 'success');
                window.whLoadMetrics();
                window.whLoadMetricLineage();
            } else {
                growl('删除失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave209：口径 SQL 编译预览（引用展开 + 环校验 + 维度解析） */
    window.whPreviewMetric = function () {
        var p = {
            metricName: val('whMetricName'),
            metricType: val('whMetricType') || 'ATOMIC',
            calibreSql: val('whMetricSql'),
            dimensions: val('whMetricDimensions')
        };
        if (!p.calibreSql) {
            growl('请填写口径 SQL', 'warning');
            return;
        }
        setMetricPreview('编译中…');
        doPoster('/warehouse/metrics/preview', p, function (response) {
            var pre = document.getElementById('whMetricPreview');
            if (!pre) {
                return;
            }
            if (response && response.success) {
                var d = response.data || {};
                var lines = [];
                lines.push('指标：' + (d.metricName || '') + ' · 类型 ' + (d.metricType || '')
                    + ' · 依赖 ' + ((d.refs && d.refs.length) ? d.refs.join(' / ') : '无')
                    + ' · 环校验 ' + (d.cycleFree ? '通过' : '存在环：' + ((d.cycle || []).join(' → ')))
                    + ' · 注册指标 ' + (d.registeredMetrics || 0) + ' 个');
                lines.push('维度：' + ((d.dimensions && d.dimensions.length) ? d.dimensions.join(' / ') : '无'));
                lines.push('编译 SQL：');
                lines.push(d.compiledSql || '');
                pre.textContent = lines.join('\n');
                growl('编译成功', 'success');
            } else {
                var msg = '编译失败：' + ((response && response.message) || '未知错误');
                pre.textContent = msg;
                growl(msg, 'danger');
            }
        });
    };

    /** Wave209：指标血缘视图（节点/依赖边/拓扑序） */
    window.whLoadMetricLineage = function () {
        setMetricPreview('血缘计算中…');
        doPoster('/warehouse/metrics/lineage', {}, function (response) {
            var pre = document.getElementById('whMetricPreview');
            if (!pre) {
                return;
            }
            if (!response || !response.success) {
                pre.textContent = '血缘查询失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var lines = [];
            lines.push('指标血缘：节点 ' + (d.nodeCount || 0) + ' 个 · 依赖边 ' + (d.edgeCount || 0)
                + ' 条 · 环校验 ' + (d.cycleFree ? '通过' : '存在环'));
            (d.edges || []).forEach(function (e) {
                lines.push('  ' + e.from + ' → ' + e.to);
            });
            lines.push('拓扑序（上游优先）：' + ((d.order || []).join(' → ') || '无'));
            var nodes = d.nodes || [];
            nodes.forEach(function (n) {
                lines.push('  · ' + n.metricName + ' [' + (n.metricType || '?') + ']'
                    + (n.missing ? '（未登记引用）' : '')
                    + ' 维度 ' + ((n.dimensions && n.dimensions.length) ? n.dimensions.join('/') : '无'));
            });
            pre.textContent = lines.join('\n');
        });
    };

    /** Wave242：指标血缘图 SVG（按深度分层布局——原子在左 · 派生在右 · 目标加粗；指标名可选） */
    window.whLoadMetricLineageSvg = function () {
        var name = (val('whMetricName') || '').replace(/^\s+|\s+$/g, '');
        doPoster('/warehouse/metrics/lineage-svg', {metricName: name}, function (response) {
            var box = document.getElementById('whMetricLineageChartBox');
            if (!response || !response.success) {
                var msg = '血缘图生成失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.innerHTML = '';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (box) {
                box.innerHTML = d.svg || '';
            }
            growl(d.summaryLine || '指标血缘图已生成', 'success');
        });
    };

    /** Wave244：指标血缘视图图（主题域过滤 + 查询执行标注 SVG——已执行节点右上角圆点） */
    window.whLoadMetricLineageViewSvg = function () {
        var name = (val('whMetricName') || '').replace(/^\s+|\s+$/g, '');
        var domain = (val('whMetricDomain') || '').replace(/^\s+|\s+$/g, '');
        doPoster('/warehouse/metrics/lineage-view-svg', {metricName: name, domain: domain}, function (response) {
            var box = document.getElementById('whMetricLineageChartBox');
            if (!response || !response.success) {
                var msg = '执行标注图生成失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.innerHTML = '';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (box) {
                box.innerHTML = d.svg || '';
            }
            var sc = d.speedCounts || {};
            var tier = ' · 耗时 快' + (sc.FAST || 0) + '/中' + (sc.MEDIUM || 0) + '/慢' + (sc.SLOW || 0);
            growl((d.summaryLine || '指标血缘执行标注图已生成') + tier, 'success');
        });
    };

    /** Wave246：指标慢查询热点排行（查询历史聚合 → 平均耗时分档排行条形图 SVG） */
    window.whLoadMetricHotspots = function () {
        doPoster('/warehouse/metrics/hotspots', {}, function (response) {
            var box = document.getElementById('whMetricHotspotChartBox');
            if (!response || !response.success) {
                var msg = '慢指标排行生成失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.innerHTML = '';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (box) {
                box.innerHTML = d.svg || '';
                var bars = box.querySelectorAll('rect.wh-hotspot-bar');
                for (var i = 0; i < bars.length; i++) {
                    (function (el) {
                        el.addEventListener('click', function () {
                            window.whLoadMetricHotspotDrill(parseInt(el.getAttribute('data-rank'), 10) || 1);
                        });
                    })(bars[i]);
                }
            }
            growl(d.summaryLine || '指标慢查询热点排行已生成', 'success');
        });
    };

    /** Wave247：指标查询历史明细下钻（单指标筛选 → 统计 + 明细 + 耗时趋势折线 SVG） */
    window.whLoadMetricHistoryDrill = function () {
        var name = (val('whMetricName') || '').replace(/^\s+|\s+$/g, '');
        doPoster('/warehouse/metrics/history-drill', {metricName: name}, function (response) {
            var box = document.getElementById('whMetricDrillChartBox');
            if (!response || !response.success) {
                var msg = '查询明细下钻失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.innerHTML = '';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (box) {
                box.innerHTML = d.svg || '';
            }
            growl(d.summaryLine || '指标查询历史明细趋势已生成', 'success');
        });
    };

    /** Wave248：指标热点下钻联动（热点排行第 rank 名 → 该指标查询明细 + 耗时趋势折线 SVG） */
    window.whLoadMetricHotspotDrill = function (rank) {
        var r = (rank === undefined || rank === null || rank === '') ? '1' : String(rank);
        doPoster('/warehouse/metrics/hotspot-drill', {rank: r}, function (response) {
            var box = document.getElementById('whMetricHotspotDrillBox');
            if (!response || !response.success) {
                var msg = '热点下钻失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.innerHTML = '';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            var drill = d.drill || {};
            if (box) {
                box.innerHTML = drill.svg || '';
            }
            var nameInput = document.getElementById('whMetricName');
            if (d.focusFound && d.focusMetric && nameInput) {
                nameInput.value = d.focusMetric;
            }
            growl(d.summaryLine || '热点下钻已生成', 'success');
        });
    };

    /** Wave249：指标域能力总览与活力自检（目录/查询/血缘汇总 + 能力编目就绪状态 + 健康度） */
    window.whLoadMetricDomainSummary = function () {
        doPoster('/warehouse/metrics/domain-summary', {}, function (response) {
            var box = document.getElementById('whMetricDomainSummaryBox');
            if (!response || !response.success) {
                var msg = '指标域总览查询失败：' + ((response && response.message) || '未知错误');
                if (box) {
                    box.style.display = 'block';
                    box.textContent = msg;
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            var lines = [];
            lines.push('指标域总览（' + (d.health || '-') + '）：' + (d.summaryLine || ''));
            var domains = d.domains || [];
            var domainText = domains.map(function (g) {
                return (g.domain || '未分组') + ' ' + (g.total || 0) + ' 个（原子 ' + (g.atomicCount || 0) + ' · 派生 ' + (g.derivedCount || 0) + '）';
            }).join('；');
            lines.push('指标目录：' + (d.metricCount || 0) + ' 个（原子 ' + (d.atomicCount || 0) + ' · 派生 ' + (d.derivedCount || 0) + ' · 有口径 ' + (d.calibreCount || 0) + '）· 主题域 ' + (d.domainCount || 0) + ' 个' + (domainText ? ' —— ' + domainText : ''));
            var dims = d.dimensions || [];
            lines.push('维度索引：' + dims.length + ' 个' + (dims.length ? ' —— ' + dims.join(' / ') : ''));
            var sc = d.speedCounts || {};
            lines.push('查询活力：执行 ' + (d.runCount || 0) + ' 次 · 已覆盖指标 ' + (d.queriedMetricCount || 0) + '/' + (d.metricCount || 0) + '（' + (d.queriedRatio || 0) + '%）· 均 ' + (d.avgDurationMs || 0) + 'ms · 总 ' + (d.totalDurationMs || 0) + 'ms · 快 ' + (sc.FAST || 0) + ' / 中 ' + (sc.MEDIUM || 0) + ' / 慢 ' + (sc.SLOW || 0));
            var unqueried = d.unqueriedMetrics || [];
            if (unqueried.length) {
                lines.push('未执行指标：' + unqueried.join(' / '));
            }
            lines.push('血缘健康：节点 ' + (d.lineageNodeCount || 0) + ' · 边 ' + (d.lineageEdgeCount || 0) + ' · 无环 ' + (d.lineageCycleFree ? '是' : '否（环 ' + (d.lineageCycleCount || 0) + '）') + ' · 缺失引用 ' + (d.lineageMissingCount || 0));
            lines.push('能力编目：就绪 ' + (d.capabilityReadyCount || 0) + '/' + (d.capabilityTotalCount || 0));
            (d.capabilities || []).forEach(function (c) {
                lines.push('  [' + (c.status || '-') + '] ' + (c.name || '') + ' ' + (c.endpoint || '') + '（' + (c.wave || '') + '）');
            });
            if (box) {
                box.style.display = 'block';
                box.textContent = lines.join('\n');
            }
            growl(d.summaryLine || '指标域总览已生成', 'success');
        });
    };

    /** Wave250：指标域总览归档快照（当期域总览 → 归档 + 对比上次 + 趋势折线） */
    window.whLoadMetricDomainArchive = function () {
        doPoster('/warehouse/metrics/domain-archive', {}, function (response) {
            window.whRenderMetricArchive(response, true);
        });
    };

    /** Wave250：指标域归档查看（只读——最新 / 上次 / 对比 / 趋势折线 SVG） */
    window.whLoadMetricDomainArchiveView = function () {
        doPoster('/warehouse/metrics/domain-archive-view', {}, function (response) {
            window.whRenderMetricArchive(response, false);
        });
    };

    /** Wave250：指标域归档结果渲染（归档与查看共用——播报行 + 对比明细 + 趋势 SVG） */
    window.whRenderMetricArchive = function (response, archived) {
        var box = document.getElementById('whMetricArchiveBox');
        var trendBox = document.getElementById('whMetricArchiveTrendBox');
        if (!response || !response.success) {
            var msg = (archived ? '指标域归档失败：' : '指标域归档查看失败：') + ((response && response.message) || '未知错误');
            if (box) {
                box.style.display = 'block';
                box.textContent = msg;
            }
            if (trendBox) {
                trendBox.innerHTML = '';
            }
            growl(msg, 'danger');
            return;
        }
        var d = response.data || {};
        var lines = [];
        lines.push(d.summaryLine || '指标域归档已生成');
        var latest = d.latest || null;
        if (latest) {
            var when = latest.capturedAt ? new Date(latest.capturedAt).toLocaleString() : '-';
            lines.push('最近快照：' + (latest.snapshotId || '-') + '（' + when + '）· 健康度 ' + (latest.health || '-')
                + ' · 指标 ' + (latest.metricCount || 0) + ' 个（原子 ' + (latest.atomicCount || 0)
                + ' · 派生 ' + (latest.derivedCount || 0) + '）');
            lines.push('查询与血缘：执行 ' + (latest.runCount || 0) + ' 次 · 已覆盖指标 ' + (latest.queriedMetricCount || 0)
                + '/' + (latest.metricCount || 0) + '（' + (latest.queriedRatio || 0) + '%）· 血缘节点 '
                + (latest.lineageNodeCount || 0) + ' · 边 ' + (latest.lineageEdgeCount || 0)
                + ' · 能力就绪 ' + (latest.capabilityReadyCount || 0) + '/' + (latest.capabilityTotalCount || 0));
        }
        var diff = d.diff || {};
        if (diff.comparable) {
            lines.push(diff.summaryLine || '');
            (diff.changes || []).forEach(function (c) {
                lines.push('  · ' + (c.label || c.field || '') + '：' + c.before + ' → ' + c.after
                    + '（' + (c.deltaText || '') + '）');
            });
        } else if (diff.summaryLine) {
            lines.push(diff.summaryLine);
        }
        if (d.snapshotId) {
            lines.push('本次快照：' + d.snapshotId + ' · 归档条数 ' + (d.total || 0)
                + (d.replaced ? '（指纹一致刷新时间）' : '') + (d.dropped ? ' · 已裁剪最旧 ' + d.dropped + ' 条' : ''));
        }
        var trend = d.trend || {};
        if (trendBox) {
            trendBox.innerHTML = trend.svg || '';
        }
        if (box) {
            box.style.display = 'block';
            box.textContent = lines.join('\n');
        }
        growl(d.summaryLine || (archived ? '指标域归档已生成' : '指标域归档查看已生成'), 'success');
    };

    /** Wave211：指标目录视图（主题域分组 + 维度索引 + 汇总） */
    window.whLoadMetricCatalog = function () {
        setMetricPreview('目录计算中…');
        doPoster('/warehouse/metrics/catalog', {}, function (response) {
            var pre = document.getElementById('whMetricPreview');
            if (!pre) {
                return;
            }
            if (!response || !response.success) {
                pre.textContent = '目录视图查询失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var lines = [];
            var s = d.summary || {};
            lines.push('指标目录：共 ' + (s.total || 0) + ' 个 · 原子 ' + (s.atomicCount || 0)
                + ' · 派生 ' + (s.derivedCount || 0)
                + ((s.dimensions && s.dimensions.length) ? ' · 维度 ' + s.dimensions.join('/') : ''));
            (d.domains || []).forEach(function (g) {
                lines.push('主题域 [' + (g.domain || '未分组') + ']：' + (g.total || 0) + ' 个'
                    + '（原子 ' + (g.atomicCount || 0) + ' · 派生 ' + (g.derivedCount || 0) + '）'
                    + ' —— ' + ((g.metricNames || []).join(' / ')));
            });
            var dims = d.dimensions || {};
            Object.keys(dims).forEach(function (dim) {
                lines.push('维度 [' + dim + ']：' + (dims[dim] || []).join(' / '));
            });
            pre.textContent = lines.join('\n');
        });
    };

    function setMetricPreview(text) {
        var pre = document.getElementById('whMetricPreview');
        if (pre) {
            pre.textContent = text;
        }
    }
    /* ===== Wave213：SCD2 物化选项（DWD 层拉链物化——SQL 建模 ↔ 拉链引擎） ===== */

    function scd2FormParams() {
        return {
            modelName: val('whScd2ModelName'),
            targetTable: val('whScd2TargetTable'),
            sourceTable: val('whScd2SourceTable'),
            strategy: val('whScd2Strategy') || 'fresh',
            sourceConnectorId: val('whScd2SourceConnector'),
            targetConnectorId: val('whScd2TargetConnector'),
            keyColumns: val('whScd2KeyColumns'),
            sourceSchema: val('whScd2Schema'),
            targetSchema: val('whScd2Schema'),
            modelSql: val('whScd2ModelSql')
        };
    }

    function setScd2Result(text) {
        var pre = document.getElementById('whScd2Result');
        if (pre) {
            pre.textContent = text;
        }
    }

    /** Wave213：SCD2 物化选项目录 */
    window.whLoadScd2Materials = function () {
        doPoster('/warehouse/scd2-material/list', {}, function (response) {
            var body = document.getElementById('whScd2Body');
            var sum = document.getElementById('whScd2Summary');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="6" class="text-tertiary">物化选项加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var list = d.materials || [];
            var html = '';
            list.forEach(function (m) {
                html += '<tr>'
                    + '<td><b>' + esc(m.modelName) + '</b></td>'
                    + '<td><code>' + esc(m.targetTable) + '</code></td>'
                    + '<td>' + esc(m.sourceTable) + '</td>'
                    + '<td><span class="badge badge-outline">' + esc(m.strategy) + '</span></td>'
                    + '<td>' + esc((m.keyColumns || []).join(', ')) + '</td>'
                    + '<td><button type="button" class="btn btn-sm btn-default" title="删除物化选项" onclick="window.whRemoveScd2Material(\'' + esc(m.id) + '\', \'' + esc(m.modelName) + '\')"><i class="fa fa-trash"></i></button></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="6" class="text-tertiary">暂无 SCD2 物化选项（上方填写并保存）</td></tr>';
            }
            body.innerHTML = html;
            if (sum) {
                var by = d.byStrategy || {};
                sum.textContent = '共 ' + (d.total || 0) + ' 个选项（fresh ' + (by.fresh || 0)
                    + ' · rebuild ' + (by.rebuild || 0) + ' · sync ' + (by.sync || 0) + '）';
            }
        });
    };

    /** Wave213：SCD2 物化选项保存（upsert by 模型名） */
    window.whSaveScd2Material = function () {
        var p = scd2FormParams();
        if (!p.modelName) {
            growl('请填写模型名', 'warning');
            return;
        }
        doPoster('/warehouse/scd2-material/save', p, function (response) {
            if (response && response.success) {
                growl('SCD2 物化选项已保存：' + p.modelName, 'success');
                window.whLoadScd2Materials();
            } else {
                growl('保存失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave213：SCD2 物化选项删除 */
    window.whRemoveScd2Material = function (id, name) {
        if (!id) {
            return;
        }
        doPoster('/warehouse/scd2-material/remove', { id: id }, function (response) {
            if (response && response.success) {
                growl('已删除物化选项：' + name, 'success');
                window.whLoadScd2Materials();
            } else {
                growl('删除失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave213：SCD2 物化计划（只读——拉链引擎入参 + DDL 骨架 + SQL 模型编译预览） */
    window.whPlanScd2Material = function () {
        setScd2Result('物化计划计算中…');
        doPoster('/warehouse/scd2-material/plan', scd2FormParams(), function (response) {
            if (response && response.success) {
                var d = response.data || {};
                var lines = [];
                lines.push('物化计划：模型 ' + (d.modelName || '—') + ' · 层 ' + (d.layerCode || '')
                    + ' · 物化 ' + (d.materialization || '') + ' · 策略 ' + (d.strategy || '')
                    + ' · 引擎 ' + (d.engine || ''));
                lines.push('业务主键：' + ((d.keyColumns && d.keyColumns.length) ? d.keyColumns.join(' / ') : '无')
                    + ' · rebuild=' + (d.rebuild ? 'true' : 'false'));
                (d.notes || []).forEach(function (n) {
                    lines.push('  · ' + n);
                });
                lines.push('拉链引擎参数：' + JSON.stringify(d.scd2Params || {}));
                lines.push('DDL 骨架（主键列示意——实际列来自源表元数据）：');
                lines.push(d.ddl || '');
                if (d.compiledSql) {
                    lines.push('SQL 模型编译：refs=' + ((d.refs && d.refs.length) ? d.refs.join(' / ') : '无')
                        + ' · 环校验 ' + (d.cycleFree ? '通过' : '存在环'));
                    lines.push(d.compiledSql);
                }
                setScd2Result(lines.join('\n'));
                growl('物化计划生成成功', 'success');
            } else {
                var msg = '物化计划失败：' + ((response && response.message) || '未知错误');
                setScd2Result(msg);
                growl(msg, 'danger');
            }
        });
    };

    /** Wave213：SCD2 物化执行（写——调用既有拉链引擎 + 执行历史落盘） */
    window.whExecuteScd2Material = function () {
        var p = scd2FormParams();
        if (!p.modelName) {
            growl('请填写模型名', 'warning');
            return;
        }
        setScd2Result('物化执行中…');
        doPoster('/warehouse/scd2-material/execute', p, function (response) {
            if (response && response.success) {
                var d = response.data || {};
                var lines = [];
                lines.push('物化执行成功：模型 ' + (d.modelName || '') + ' · 策略 ' + (d.strategy || '')
                    + ' · 引擎 ' + (d.engine || '') + ' · 耗时 ' + (d.durationMs == null ? 0 : d.durationMs) + 'ms');
                if (d.strategy === 'sync') {
                    lines.push('增量封开链：新增 ' + (d.newCount || 0) + ' · 变更 ' + (d.changedCount || 0)
                        + ' · 封链 ' + (d.closedCount || 0) + ' · 开链 ' + (d.openedCount || 0)
                        + ' · 源删除 ' + (d.removedCount || 0));
                } else {
                    lines.push('全量构建：开链 ' + (d.insertRows || 0) + ' 行 · 目标表 '
                        + ((d.result && d.result.targetTable) || d.targetTable || ''));
                }
                lines.push('结果：' + JSON.stringify(d.result || {}));
                setScd2Result(lines.join('\n'));
                growl('SCD2 物化执行成功', 'success');
                window.whLoadScd2History();
            } else {
                var msg = '物化执行失败：' + ((response && response.message) || '未知错误');
                setScd2Result(msg);
                growl(msg, 'danger');
            }
        });
    };

    /** Wave213：SCD2 物化执行历史（新 → 旧） */
    window.whLoadScd2History = function () {
        doPoster('/warehouse/scd2-material/history', {}, function (response) {
            var body = document.getElementById('whScd2HistoryBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="7" class="text-tertiary">执行历史加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var runs = d.runs || [];
            var html = '';
            runs.forEach(function (r) {
                var summary = r.strategy === 'sync'
                    ? ('新增 ' + (r.newCount || 0) + ' / 变更 ' + (r.changedCount || 0) + ' / 开链 ' + (r.openedCount || 0))
                    : ('开链 ' + (r.insertRows || 0) + ' 行');
                html += '<tr>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(fmtTime(r.executedAt)) + '</td>'
                    + '<td><b>' + esc(r.modelName) + '</b></td>'
                    + '<td><code>' + esc(r.targetTable) + '</code></td>'
                    + '<td><span class="badge badge-outline">' + esc(r.strategy) + '</span></td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(r.engine) + '</td>'
                    + '<td class="text-tertiary">' + esc(r.durationMs == null ? 0 : r.durationMs) + 'ms</td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(summary) + '</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="7" class="text-tertiary">暂无物化执行历史（上方填写并执行物化）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    /* ===== Wave214：入仓链路运维（入仓任务延迟监控 · 告警 · 异常恢复——对接巡检） ===== */

    function ingestFormParams() {
        return {
            taskId: val('whIngestTaskId'),
            taskName: val('whIngestTaskName'),
            taskType: val('whIngestTaskType') || 'SYNC',
            connectorId: val('whIngestConnector'),
            targetTable: val('whIngestTargetTable'),
            expectedIntervalMinutes: val('whIngestInterval'),
            lastSuccessAt: val('whIngestLastSuccess'),
            warnMinutes: val('whIngestWarnMinutes'),
            criticalMinutes: val('whIngestCriticalMinutes'),
            snoozeUntil: val('whIngestSnoozeUntil'),
            enabled: val('whIngestEnabled') || 'true'
        };
    }

    function setIngestResult(text) {
        var pre = document.getElementById('whIngestResult');
        if (pre) {
            pre.textContent = text;
        }
    }

    function ingestLevelLine(level) {
        if (level === 'OK') {
            return '正常';
        }
        if (level === 'WARN') {
            return '延迟告警';
        }
        if (level === 'CRITICAL') {
            return '严重延迟';
        }
        if (level === 'UNKNOWN') {
            return '无入仓记录';
        }
        if (level === 'DISABLED') {
            return '已停用';
        }
        return String(level || '—');
    }

    /** Wave214：入仓链路状态结果渲染（评估 + 新增告警 + 持续告警 + 异常恢复） */
    function renderIngestEvaluations(d) {
        var lines = [];
        lines.push('入仓链路状态：' + (d.summaryLine || ''));
        (d.evaluations || []).forEach(function (e) {
            lines.push('  · ' + (e.taskName || e.taskId || '—') + ' [' + (e.taskType || 'SYNC') + '] '
                + ingestLevelLine(e.delayLevel) + '（延迟 ' + (e.delayText || '—')
                + ' / 期望 ' + (e.expectedIntervalMinutes || 0) + ' 分钟 · 来源 ' + (e.lastSuccessSource || 'none')
                + (e.warnMinutes ? ' · 阈值 ' + e.warnMinutes + '/' + e.criticalMinutes + ' 分钟' : '')
                + (e.consecutiveAlertRounds ? ' · 连续告警 ' + e.consecutiveAlertRounds + ' 轮' : '')
                + (e.snoozeUntil && e.snoozeUntil > (d.now || Date.now()) ? ' · 静默至 ' + fmtTime(e.snoozeUntil) : '')
                + '）');
        });
        (d.newAlerts || []).forEach(function (a) {
            lines.push('  [新增告警] ' + (a.taskName || '') + ' · ' + ingestLevelLine(a.level)
                + ' · 延迟 ' + (a.delayText || ''));
        });
        (d.ongoingAlerts || []).forEach(function (a) {
            lines.push('  [持续告警] ' + (a.taskName || '') + ' · ' + ingestLevelLine(a.level)
                + ' · 延迟 ' + (a.delayText || ''));
        });
        (d.recoveries || []).forEach(function (r) {
            lines.push('  [异常恢复] ' + (r.taskName || '') + ' · ' + (r.fromLevel || '') + ' → '
                + (r.toLevel || '') + ' · 延迟 ' + (r.delayText || ''));
        });
        if (d.notifySummaryLine) {
            lines.push('通知规划（下一轮巡检落盘）：' + d.notifySummaryLine);
        }
        var planned = d.plannedNotifications || d.notifications || [];
        planned.forEach(function (n) {
            lines.push('  [通知·' + ingestNotifyTypeName(n.type) + '] ' + (n.message || ''));
        });
        return lines.join('\n');
    }

    /** Wave215：通知类型中文名（NEW_ALERT / ONGOING_ALERT / RECOVERY） */
    function ingestNotifyTypeName(type) {
        if (type === 'NEW_ALERT') {
            return '新增告警';
        }
        if (type === 'ONGOING_ALERT') {
            return '持续提醒';
        }
        if (type === 'RECOVERY') {
            return '异常恢复';
        }
        return String(type || '—');
    }

    /** Wave214：入仓监控项目录 */
    window.whLoadIngestMonitors = function () {
        doPoster('/warehouse/ingest-ops/list', {}, function (response) {
            var body = document.getElementById('whIngestBody');
            var sum = document.getElementById('whIngestSummary');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="8" class="text-tertiary">入仓监控项加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var list = d.monitors || [];
            var html = '';
            list.forEach(function (m) {
                var thresholdText = (m.warnMinutes && m.criticalMinutes)
                    ? (m.warnMinutes + ' / ' + m.criticalMinutes) : '按周期倍数';
                if (m.snoozeUntil && m.snoozeUntil > Date.now()) {
                    thresholdText += ' · 静默至 ' + fmtTime(m.snoozeUntil);
                }
                html += '<tr>'
                    + '<td><b>' + esc(m.taskName) + '</b></td>'
                    + '<td><code>' + esc(m.taskId || '—') + '</code></td>'
                    + '<td><span class="badge badge-outline">' + esc(m.taskType || 'SYNC') + '</span></td>'
                    + '<td>' + esc(m.expectedIntervalMinutes == null ? 0 : m.expectedIntervalMinutes) + ' 分钟</td>'
                    + '<td>' + esc(thresholdText) + '</td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(m.lastSuccessAt ? fmtTime(m.lastSuccessAt) : '回退任务目录') + '</td>'
                    + '<td>' + (m.enabled === false ? '停用' : '启用') + '</td>'
                    + '<td><button type="button" class="btn btn-sm btn-default" title="删除监控项" onclick="window.whRemoveIngestMonitor(\'' + esc(m.id) + '\', \'' + esc(m.taskName) + '\')"><i class="fa fa-trash"></i></button></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="8" class="text-tertiary">暂无入仓监控项（上方填写并保存）</td></tr>';
            }
            body.innerHTML = html;
            if (sum) {
                sum.textContent = '共 ' + (d.total || 0) + ' 个监控项（启用 ' + (d.enabledCount || 0)
                    + ' · 停用 ' + (d.disabledCount || 0) + '）';
            }
        });
    };

    /** Wave214：入仓监控项保存（upsert by 任务ID优先 / 任务名） */
    window.whSaveIngestMonitor = function () {
        var p = ingestFormParams();
        if (!p.taskId && !p.taskName) {
            growl('任务名或任务ID至少填写一项', 'warning');
            return;
        }
        doPoster('/warehouse/ingest-ops/save', p, function (response) {
            if (response && response.success) {
                growl('入仓监控项已保存：' + ((response.data && response.data.taskName) || p.taskName), 'success');
                window.whLoadIngestMonitors();
            } else {
                growl('保存失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave214：入仓监控项删除 */
    window.whRemoveIngestMonitor = function (id, name) {
        if (!id) {
            return;
        }
        doPoster('/warehouse/ingest-ops/remove', { id: id }, function (response) {
            if (response && response.success) {
                growl('已删除入仓监控项：' + name, 'success');
                window.whLoadIngestMonitors();
            } else {
                growl('删除失败：' + ((response && response.message) || '未知错误'), 'danger');
            }
        });
    };

    /** Wave214：入仓链路运维状态评估（只读——不落盘，巡检 0.85 段同端点） */
    window.whShowIngestStatus = function () {
        setIngestResult('入仓链路状态评估中…');
        doPoster('/warehouse/ingest-ops/status', {}, function (response) {
            if (response && response.success) {
                setIngestResult(renderIngestEvaluations(response.data || {}));
                growl('入仓链路状态评估完成', 'success');
            } else {
                var msg = '状态评估失败：' + ((response && response.message) || '未知错误');
                setIngestResult(msg);
                growl(msg, 'danger');
            }
        });
    };

    /** Wave214：执行一轮入仓链路运维巡检（写——告警/恢复判定 + 历史落盘） */
    window.whRunIngestOps = function () {
        setIngestResult('入仓链路巡检执行中…');
        doPoster('/warehouse/ingest-ops/run', {}, function (response) {
            if (response && response.success) {
                var d = response.data || {};
                var lines = [renderIngestEvaluations(d)];
                lines.push('本轮巡检完成：耗时 ' + (d.durationMs == null ? 0 : d.durationMs) + 'ms · 新告警 '
                    + (d.newAlertCount || 0) + ' · 持续告警 ' + (d.ongoingAlertCount || 0)
                    + ' · 恢复 ' + (d.recoveredCount || 0));
                setIngestResult(lines.join('\n'));
                growl('入仓链路巡检完成（历史已落盘）', 'success');
                window.whLoadIngestHistory();
            } else {
                var msg = '巡检执行失败：' + ((response && response.message) || '未知错误');
                setIngestResult(msg);
                growl(msg, 'danger');
            }
        });
    };

    /** Wave214：入仓运维巡检历史（新 → 旧） */
    window.whLoadIngestHistory = function () {
        doPoster('/warehouse/ingest-ops/history', {}, function (response) {
            var body = document.getElementById('whIngestHistoryBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="7" class="text-tertiary">巡检历史加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var runs = d.runs || [];
            var html = '';
            runs.forEach(function (r) {
                var s = r.summary || {};
                html += '<tr>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(fmtTime(r.runAt)) + '</td>'
                    + '<td>' + (s.total || 0) + ' 项（正常 ' + (s.ok || 0) + ' / 告警 ' + (s.alertCount || 0) + '）</td>'
                    + '<td style="font-size:12px;">' + esc(r.summaryLine || '') + '</td>'
                    + '<td>' + (r.newAlertCount || 0) + '</td>'
                    + '<td>' + (r.ongoingAlertCount || 0) + '</td>'
                    + '<td>' + (r.recoveredCount || 0) + '</td>'
                    + '<td class="text-tertiary">' + esc(r.durationMs == null ? 0 : r.durationMs) + 'ms</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="7" class="text-tertiary">暂无入仓巡检历史（上方点击「执行巡检」）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    /** Wave215：入仓告警通知记录（站内通知箱——新 → 旧） */
    window.whLoadIngestNotifications = function () {
        doPoster('/warehouse/ingest-ops/notifications', { limit: '50' }, function (response) {
            var body = document.getElementById('whIngestNotifyBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="7" class="text-tertiary">通知记录加载失败</td></tr>';
                return;
            }
            var d = response.data || {};
            var list = d.notifications || [];
            var html = '';
            list.forEach(function (n) {
                html += '<tr>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + esc(fmtTime(n.notifyAt)) + '</td>'
                    + '<td><span class="badge badge-outline">' + esc(ingestNotifyTypeName(n.type)) + '</span></td>'
                    + '<td>' + esc(ingestLevelLine(n.level)) + '</td>'
                    + '<td>' + esc(n.taskName || '—') + '</td>'
                    + '<td>' + esc(n.delayText || '—') + '</td>'
                    + '<td style="font-size:12px;">' + esc(n.message || '') + '</td>'
                    + '<td class="text-tertiary">' + esc(n.channel || 'outbox') + '</td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="7" class="text-tertiary">暂无入仓告警通知（执行巡检产生告警/恢复通知后落盘）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    /** Wave216：webhook 配置保存（归一校验 + enabled） */
    window.whWebhookSave = function () {
        var params = {
            url: val('whWebhookUrl'),
            secret: val('whWebhookSecret'),
            timeoutMs: val('whWebhookTimeout'),
            retry: val('whWebhookRetry'),
            types: val('whWebhookTypes')
        };
        doPoster('/warehouse/ingest-ops/webhook/save', params, function (response) {
            var pre = document.getElementById('whIngestResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = 'webhook 配置已保存：' + JSON.stringify(response.data);
                }
            } else if (pre) {
                pre.textContent = 'webhook 保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave216：webhook 连通性测试（真实投递测试载荷） */
    window.whWebhookTest = function () {
        doPoster('/warehouse/ingest-ops/webhook/test', {}, function (response) {
            var pre = document.getElementById('whIngestResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = 'webhook 测试 ' + (d.status || '?') + '：httpCode=' + (d.httpCode == null ? '—' : d.httpCode)
                        + ' 耗时 ' + (d.durationMs || 0) + 'ms'
                        + (d.error ? ' 错误: ' + d.error : '');
                }
            } else if (pre) {
                pre.textContent = 'webhook 测试失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave216：webhook 配置删除 */
    window.whWebhookRemove = function () {
        doPoster('/warehouse/ingest-ops/webhook/remove', {}, function (response) {
            var pre = document.getElementById('whIngestResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = 'webhook 配置已删除（通知仅保留站内通知箱）';
                }
            } else if (pre) {
                pre.textContent = 'webhook 删除失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave218：表数据追踪——目标列表加载 */
    window.whTrackerLoad = function () {
        doPoster('/warehouse/tracker/list', {}, function (response) {
            var body = document.getElementById('whTrackerBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<tr><td colspan="7" class="text-tertiary">追踪目标加载失败</td></tr>';
                return;
            }
            var list = (response.data || {}).targets || [];
            var html = '';
            list.forEach(function (t) {
                var latest = t.latestSnapshot || {};
                html += '<tr><td>' + esc(t.targetKey || '') + '</td>'
                    + '<td>' + esc(t.connectorId || '') + '</td>'
                    + '<td>' + esc(t.schema || '—') + '</td>'
                    + '<td>' + esc(t.table || '') + '</td>'
                    + '<td>' + (t.snapshotCount || 0) + '</td>'
                    + '<td>' + (latest.rowCount == null ? '—' : latest.rowCount) + '</td>'
                    + '<td><button class="btn btn-xs btn-default" onclick="window.whTrackerRemove(\'' + esc(t.targetKey || '') + '\')">删除</button></td>'
                    + '</tr>';
            });
            if (!html) {
                html = '<tr><td colspan="7" class="text-tertiary">暂无追踪目标（添加连接器与表名开始追踪）</td></tr>';
            }
            body.innerHTML = html;
        });
    };

    /** Wave218：添加追踪目标 */
    window.whTrackerAdd = function () {
        doPoster('/warehouse/tracker/add', {
            connectorId: tval('whTrackerConnector'),
            schema: tval('whTrackerSchema'),
            table: tval('whTrackerTable')
        }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = '追踪目标已添加：' + JSON.stringify(response.data);
                }
                window.whTrackerLoad();
            } else if (pre) {
                pre.textContent = '添加失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave228：通知中心一体化聚合（三源统一视图——新到旧 + 分源未读） */
    window.whNotifyHub = function () {
        doPoster('/warehouse/notify-hub/summary', { limit: 30 }, function (response) {
            var line = document.getElementById('whNotifyHubLine');
            var box = document.getElementById('whNotifyHubBox');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '通知中心加载失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = d.summaryLine || '';
            }
            if (box) {
                var html = '';
                (d.notifications || []).forEach(function (n) {
                    html += '<div style="padding:2px 0; border-bottom:1px dashed #eee;">'
                        + '<span class="badge badge-outline">' + esc(hubSourceName(n.source)) + '</span> '
                        + esc(n.type || '') + ' · ' + esc(n.level || '') + ' · ' + esc(n.message || '')
                        + '</div>';
                });
                box.innerHTML = html || '<div class="text-tertiary">三源均无通知</div>';
            }
        });
    };

    /** Wave228：源中文名 */
    function hubSourceName(source) {
        if (source === 'TRACKER') { return '追踪'; }
        if (source === 'QUALITY') { return '质量'; }
        if (source === 'INGEST') { return '运维'; }
        return source || '';
    }

    /** Wave228：通知中心筛选聚合（来源/级别/仅未读——统一条目 + 三源统计 + 播报行） */
    window.whNotifyCenterLoad = function () {
        var line = document.getElementById('whNotifyHubLine');
        var box = document.getElementById('whNotifyHubBox');
        if (!line && !box) {
            return;
        }
        doPoster('/warehouse/notify-center/overview', {
            source: val('whNotifyCenterSource') || 'ALL',
            level: val('whNotifyCenterLevel') || 'ALL',
            onlyUnread: val('whNotifyCenterOnlyUnread') || 'false',
            limit: '30'
        }, function (response) {
            if (!response || !response.success) {
                var msg = '通知中心加载失败：' + ((response && response.message) || '未知错误');
                if (line) {
                    line.textContent = msg;
                }
                if (box) {
                    box.innerHTML = '<div class="text-tertiary">' + esc(msg) + '</div>';
                }
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = (d.summaryLine || '')
                    + (d.returned < d.total ? ' · 过滤命中 ' + d.total + ' 条 · 显示前 ' + d.returned + ' 条' : '');
            }
            if (box) {
                var html = '';
                (d.feed || []).forEach(function (n) {
                    html += '<div style="padding:2px 0; border-bottom:1px dashed #eee;">'
                        + '<span class="badge badge-outline">' + esc(n.sourceText || hubSourceName(n.source)) + '</span> '
                        + '<span style="font-size:11px;" class="text-tertiary">' + esc(fmtTime(n.notifyAt)) + '</span> '
                        + (n.read ? '' : '<b>[未读]</b> ')
                        + esc(n.typeText || n.type || '') + ' · ' + esc(n.level || '') + ' · ' + esc(n.message || '')
                        + '</div>';
                });
                box.innerHTML = html || '<div class="text-tertiary">暂无匹配通知（可放宽过滤条件）</div>';
            }
        });
    };

    /** Wave228：通知中心全部标记已读（三源 lastReadAt 一次落盘） */
    window.whNotifyCenterMarkAllRead = function () {
        doPoster('/warehouse/notify-center/mark-all-read', {}, function (response) {
            var line = document.getElementById('whNotifyHubLine');
            if (response && response.success) {
                var d = response.data || {};
                if (line) {
                    line.textContent = d.summaryLine || '通知中心已全部标记已读';
                }
                window.whNotifyCenterLoad();
            } else if (line) {
                line.textContent = '通知中心标记已读失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave229：通知渠道统一配置总览（三渠道独立视图 + 生效配置 + 统一配置脱敏视图） */
    window.whNotifyChannelOverview = function () {
        doPoster('/warehouse/notify-channel/overview', {}, function (response) {
            var line = document.getElementById('whNotifyChannelLine');
            var box = document.getElementById('whNotifyChannelBox');
            if (!response || !response.success) {
                if (line) { line.textContent = '通知渠道加载失败：' + ((response && response.message) || '未知错误'); }
                return;
            }
            var d = response.data || {};
            if (line) { line.textContent = d.summaryLine || ''; }
            if (box) {
                var html = '';
                (d.effective || []).forEach(function (e) {
                    var own = {};
                    (d.channels || []).forEach(function (c) { if (c.channel === e.channel) { own = c; } });
                    html += '<div style="padding:2px 0; border-bottom:1px dashed #eee;">'
                        + '<span class="badge badge-outline">' + esc(e.channelText || e.channel) + '</span> '
                        + '独立：' + (own.configured ? (own.enabled ? '已配置启用' : '已配置停用') : '未配置')
                        + (own.url ? ' ' + esc(own.url) : '')
                        + ' · 生效：' + esc(e.sourceText || e.source || '')
                        + (e.source && e.source !== 'NONE' ? ' → ' + esc(e.url || '') + '（超时 ' + esc(e.timeoutMs) + 'ms · 重试 ' + esc(e.retry) + (e.secretSet ? ' · 密钥已设' : '') + '）' : '')
                        + '</div>';
                });
                var u = d.unified || {};
                html += '<div style="padding:2px 0;">统一渠道配置：'
                    + (u.configured ? ('模式 ' + esc(u.mode) + ' · ' + (u.enabled ? '启用' : '停用') + ' · ' + esc(u.url || '') + ' · 渠道 ' + esc((u.channels || []).join(',')) + '（超时 ' + esc(u.timeoutMs) + 'ms · 重试 ' + esc(u.retry) + (u.secretSet ? ' · 密钥已设' : '') + '）') : '未配置（各渠道独立配置生效）')
                    + '</div>';
                box.innerHTML = html;
            }
        });
    };

    /** Wave229：保存统一渠道配置（归一校验 → 原子落盘 → 刷新总览） */
    window.whNotifyChannelSave = function () {
        doPoster('/warehouse/notify-channel/unified-save', {
            mode: val('whNotifyChMode') || 'INDEPENDENT',
            url: val('whNotifyChUrl'),
            secret: val('whNotifyChSecret'),
            timeoutMs: val('whNotifyChTimeout'),
            retry: val('whNotifyChRetry'),
            channels: val('whNotifyChannels'),
            enabled: val('whNotifyChEnabled') || 'true'
        }, function (response) {
            var line = document.getElementById('whNotifyChannelLine');
            if (response && response.success) {
                growl('统一渠道配置已保存', 'success');
                window.whNotifyChannelOverview();
            } else if (line) {
                line.textContent = '统一配置保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave229：删除统一渠道配置（各渠道独立配置恢复生效） */
    window.whNotifyChannelRemove = function () {
        doPoster('/warehouse/notify-channel/unified-remove', {}, function (response) {
            var line = document.getElementById('whNotifyChannelLine');
            if (response && response.success) {
                growl('统一渠道配置已删除', 'success');
                window.whNotifyChannelOverview();
            } else if (line) {
                line.textContent = '统一配置删除失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave229：渠道连通测试（按生效配置真实投递测试载荷） */
    window.whNotifyChannelTest = function () {
        doPoster('/warehouse/notify-channel/test', { channel: val('whNotifyChTestChannel') }, function (response) {
            var line = document.getElementById('whNotifyChannelLine');
            if (response && response.success) {
                var d = response.data || {};
                if (line) { line.textContent = d.summaryLine || ''; }
                growl(d.summaryLine || '连通测试完成', response.data && response.data.status === 'SENT' ? 'success' : 'danger');
            } else if (line) {
                line.textContent = '连通测试失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave218：采集快照（差异对比） */
    window.whTrackerSnapshot = function () {
        doPoster('/warehouse/tracker/snapshot', {}, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var lines = [];
                var collected = (response.data || {}).collected || [];
                collected.forEach(function (c) {
                    var d = c.diff;
                    lines.push('[' + (c.table || '') + '] 快照行数 ' + ((c.snapshot || {}).rowCount == null ? '—' : c.snapshot.rowCount)
                        + ' · 列 ' + ((c.snapshot || {}).columnCount || 0)
                        + (d ? ' · 差异: ' + (d.summaryLine || '') : ' · 首次快照（基线）'));
                });
                if (pre) {
                    pre.textContent = lines.join('\n') || '无追踪目标（先添加目标再采集）';
                }
                window.whTrackerLoad();
            } else if (pre) {
                pre.textContent = '快照采集失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave218：快照历史（差异链） */
    window.whTrackerHistory = function () {
        var key = tval('whTrackerKey');
        doPoster('/warehouse/tracker/history', { targetKey: key }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['目标 ' + (d.targetKey || '—') + ' · 快照 ' + (d.snapshotCount || 0) + ' 条'];
                (d.diffChain || []).forEach(function (diff, i) {
                    lines.push((i + 1) + '. ' + (diff.summaryLine || ''));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
            } else if (pre) {
                pre.textContent = '历史查询失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave218：删除追踪目标 */
    window.whTrackerRemove = function (key) {
        doPoster('/warehouse/tracker/remove', { targetKey: key }, function (response) {
            if (response && response.success) {
                window.whTrackerLoad();
            }
        });
    };

    /** Wave219：表数据追踪——定时轮询配置与状态加载 */
    window.whTrackerScheduleLoad = function () {
        doPoster('/warehouse/tracker/schedule', {}, function (response) {
            var line = document.getElementById('whTrackerScheduleLine');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '定时采集状态加载失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            var en = document.getElementById('whTrackerSchEnabled');
            if (en) {
                en.value = d.enabled ? 'true' : 'false';
            }
            var iv = document.getElementById('whTrackerSchInterval');
            if (iv) {
                iv.value = d.intervalMinutes || 30;
            }
            var ks = document.getElementById('whTrackerSchKeys');
            if (ks) {
                ks.value = (d.targetKeys || []).join(',');
            }
            if (line) {
                line.textContent = d.summaryLine || '';
            }
        });
    };

    /** Wave219：保存定时轮询配置 */
    window.whTrackerScheduleSave = function () {
        var en = document.getElementById('whTrackerSchEnabled');
        doPoster('/warehouse/tracker/schedule-save', {
            enabled: en ? en.value : 'true',
            intervalMinutes: tval('whTrackerSchInterval'),
            targetKeys: tval('whTrackerSchKeys')
        }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = '定时配置已保存：' + (d.summaryLine || '');
                }
                window.whTrackerScheduleLoad();
            } else if (pre) {
                pre.textContent = '定时配置保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave219：立即执行一轮轮询采集 */
    window.whTrackerScheduleRun = function () {
        doPoster('/warehouse/tracker/schedule-run', {}, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['第 ' + (d.roundNo || 0) + ' 轮 · ' + (d.summaryLine || '')];
                (d.collected || []).forEach(function (c) {
                    var diff = c.diff;
                    lines.push('[' + (c.table || '') + '] 行数 ' + ((c.snapshot || {}).rowCount == null ? '—' : c.snapshot.rowCount)
                        + (diff ? ' · 差异: ' + (diff.summaryLine || '') : ' · 首次快照（基线）'));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
                window.whTrackerLoad();
                window.whTrackerScheduleLoad();
            } else if (pre) {
                pre.textContent = '轮询采集失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave219：轮询轮次历史 */
    window.whTrackerScheduleHistory = function () {
        doPoster('/warehouse/tracker/schedule-runs', { limit: 10 }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['轮询历史（显示 ' + (d.returned || 0) + ' / 共 ' + (d.total || 0) + ' 轮）'];
                (d.rounds || []).forEach(function (r) {
                    lines.push('#' + (r.roundNo || '-') + ' ' + fmtTime(r.pollAt) + ' [' + (r.trigger || 'manual')
                        + '] ' + (r.summaryLine || ''));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
            } else if (pre) {
                pre.textContent = '轮询历史查询失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：追踪变更通知配置与状态加载 */
    window.whTrackerNotifyLoad = function () {
        doPoster('/warehouse/tracker/notify-config', {}, function (response) {
            var line = document.getElementById('whTrackerNotifyLine');
            if (!response || !response.success) {
                if (line) {
                    line.textContent = '变更通知状态加载失败：' + ((response && response.message) || '未知错误');
                }
                return;
            }
            var d = response.data || {};
            var en = document.getElementById('whTrackerNotifyEnabled');
            if (en) {
                en.value = d.enabled ? 'true' : 'false';
            }
            var cd = document.getElementById('whTrackerNotifyCooldown');
            if (cd) {
                cd.value = (d.cooldownRounds == null ? 3 : d.cooldownRounds);
            }
            var wh = d.webhook || {};
            var url = document.getElementById('whTrackerWebhookUrl');
            if (url && wh.configured) {
                url.value = wh.url || '';
            }
            var types = document.getElementById('whTrackerWebhookTypes');
            if (types && wh.configured) {
                types.value = (wh.types || []).join(',');
            }
            if (line) {
                line.textContent = (d.summaryLine || '') + (wh.configured
                    ? ' · webhook ' + (wh.enabled ? '启用' : '停用') + ' ' + (wh.url || '')
                    : ' · webhook 未配置');
            }
        });
    };

    /** Wave220：保存追踪变更通知配置 */
    window.whTrackerNotifySave = function () {
        var en = document.getElementById('whTrackerNotifyEnabled');
        doPoster('/warehouse/tracker/notify-save', {
            enabled: en ? en.value : 'true',
            cooldownRounds: tval('whTrackerNotifyCooldown')
        }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = '通知配置已保存：' + ((response.data || {}).summaryLine || '');
                }
                window.whTrackerNotifyLoad();
            } else if (pre) {
                pre.textContent = '通知配置保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：变更通知历史查看 */
    window.whTrackerNotifyList = function () {
        doPoster('/warehouse/tracker/notify-history', { limit: 20 }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                var lines = ['变更通知（显示 ' + (d.returned || 0) + ' / 共 ' + (d.total || 0)
                    + ' 条 · 未读 ' + (d.unread || 0) + '）'];
                (d.notifications || []).forEach(function (n) {
                    lines.push('[' + (n.type || '') + '] ' + fmtTime(n.notifyAt) + ' ' + (n.level || '')
                        + (n.escalated ? '(升级)' : '') + ' · ' + (n.message || ''));
                });
                if (pre) {
                    pre.textContent = lines.join('\n');
                }
                window.whTrackerNotifyLoad();
            } else if (pre) {
                pre.textContent = '变更通知查询失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：标记变更通知全部已读 */
    window.whTrackerNotifyRead = function () {
        doPoster('/warehouse/tracker/notify-mark-read', {}, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = '变更通知已全部标记已读：共 ' + (d.total || 0) + ' 条 · 未读 '
                        + (d.unread || 0) + ' 条';
                }
                window.whTrackerNotifyLoad();
            } else if (pre) {
                pre.textContent = '标记已读失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：保存追踪通知 webhook 配置 */
    window.whTrackerNotifyWebhookSave = function () {
        doPoster('/warehouse/tracker/notify-webhook/save', {
            url: tval('whTrackerWebhookUrl'),
            secret: tval('whTrackerWebhookSecret'),
            types: tval('whTrackerWebhookTypes')
        }, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = '追踪通知 webhook 已保存：' + (d.url || '')
                        + ' · 类型 ' + ((d.types || []).join(',') || '全部');
                }
                window.whTrackerNotifyLoad();
            } else if (pre) {
                pre.textContent = 'webhook 保存失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：追踪通知 webhook 连通测试 */
    window.whTrackerNotifyWebhookTest = function () {
        doPoster('/warehouse/tracker/notify-webhook/test', {}, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = 'webhook 连通测试：' + (d.status || '')
                        + (d.httpCode != null ? ' · HTTP ' + d.httpCode : '')
                        + (d.durationMs != null ? ' · 耗时 ' + d.durationMs + 'ms' : '')
                        + (d.error ? ' · ' + d.error : '');
                }
            } else if (pre) {
                pre.textContent = 'webhook 连通测试失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave220：删除追踪通知 webhook 配置 */
    window.whTrackerNotifyWebhookRemove = function () {
        doPoster('/warehouse/tracker/notify-webhook/remove', {}, function (response) {
            var pre = document.getElementById('whTrackerResult');
            if (response && response.success) {
                if (pre) {
                    pre.textContent = '追踪通知 webhook 已删除（configured=' + ((response.data || {}).configured) + '）';
                }
                window.whTrackerNotifyLoad();
            } else if (pre) {
                pre.textContent = 'webhook 删除失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave218：追踪输入框取值 */
    function tval(id) {
        var el = document.getElementById(id);
        return el ? (el.value || '') : '';
    }

    /** Wave217：数仓能力全景（六域 chips + 播报行） */
    window.whLoadLandscape = function () {
        doPoster('/warehouse/landscape/summary', {}, function (response) {
            var chips = document.getElementById('whLandscapeChips');
            var line = document.getElementById('whLandscapeLine');
            if (!chips || !line) {
                return;
            }
            if (!response || !response.success) {
                line.textContent = '数仓全景加载失败：' + ((response && response.message) || '未知错误');
                return;
            }
            var d = response.data || {};
            var domains = d.domains || [];
            var html = '';
            domains.forEach(function (dm) {
                html += '<span style="display:inline-block; padding:3px 10px; border:1px solid #d0d7de; border-radius:12px; background:#fff; font-size:12px;">'
                    + esc(dm.name || '—') + ' <b>' + (dm.count || 0) + '</b>'
                    + ' <span class="text-tertiary">· ' + esc(dm.detail || '—') + '</span></span>';
            });
            chips.innerHTML = html || '<span class="text-tertiary">暂无数据</span>';
            line.textContent = d.summaryLine || '';
        });
    };

    /** Wave216：输入框取值 */
    function val(id) {
        var el = document.getElementById(id);
        return el ? (el.value || '') : '';
    }

    /** Wave215 增值：标记通知箱全部已读（lastReadAt 落盘——之后新通知计未读） */
    window.whMarkIngestRead = function () {
        doPoster('/warehouse/ingest-ops/mark-read', {}, function (response) {
            var pre = document.getElementById('whIngestResult');
            if (response && response.success) {
                var d = response.data || {};
                if (pre) {
                    pre.textContent = '通知已全部标记已读：共 ' + (d.total || 0) + ' 条 · 未读 '
                        + (d.unread || 0) + ' 条';
                }
                window.whLoadIngestNotifications();
            } else if (pre) {
                pre.textContent = '标记已读失败：' + ((response && response.message) || '未知错误');
            }
        });
    };

    /** Wave236：抽样比对输入参数（分表名可选——空则两侧同表 table） */
    function whSampleParams() {
        return {
            sourceConnectorId: val('whSampleSourceConnector'),
            targetConnectorId: val('whSampleTargetConnector'),
            table: val('whSampleTable'),
            sourceTable: val('whSampleSourceTable'),
            targetTable: val('whSampleTargetTable'),
            keyColumn: val('whSampleKeyColumn'),
            sampleSize: val('whSampleSize'),
            columns: val('whSampleColumns')
        };
    }

    /** Wave236：行级抽样比对——执行比对并渲染（播报行 + 差异明细表 + 按列汇总表） */
    window.whSampleCompareRun = function () {
        var pre = document.getElementById('whSampleCompareLine');
        if (pre) {
            pre.textContent = '抽样比对执行中…';
        }
        doPoster('/warehouse/sample-compare/run', whSampleParams(), function (response) {
            var line = document.getElementById('whSampleCompareLine');
            var body = document.getElementById('whSampleMismatchBody');
            var colBody = document.getElementById('whSampleColumnBody');
            if (!response || !response.success) {
                var msg = '抽样比对失败：' + ((response && response.message) || '未知错误');
                if (line) {
                    line.textContent = msg;
                }
                if (body) {
                    body.innerHTML = '<tr><td colspan="5" class="text-tertiary">' + esc(msg) + '</td></tr>';
                }
                if (colBody) {
                    colBody.innerHTML = '<tr><td colspan="2" class="text-tertiary">按列差异汇总不可用</td></tr>';
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = (d.summaryLine || '') + (d.identical ? ' · 两侧抽样一致' : ' · 存在差异');
            }
            var html = '';
            (d.missingInSource || []).forEach(function (m) {
                html += '<tr><td><span class="badge" style="background:#d73a49;">源缺失</span></td><td>'
                    + esc(m && m.key) + '</td><td>—</td><td>—</td><td>—</td></tr>';
            });
            (d.missingInTarget || []).forEach(function (m) {
                html += '<tr><td><span class="badge" style="background:#dbab09;">目标缺失</span></td><td>'
                    + esc(m && m.key) + '</td><td>—</td><td>—</td><td>—</td></tr>';
            });
            (d.valueMismatch || []).forEach(function (m) {
                html += '<tr><td><span class="badge" style="background:#0366d6;">值不一致</span></td><td>'
                    + esc(m && m.key) + '</td><td>' + esc(m && m.column) + '</td><td>'
                    + esc(m && m.source != null ? m.source : '(NULL)') + '</td><td>'
                    + esc(m && m.target != null ? m.target : '(NULL)') + '</td></tr>';
            });
            if (body) {
                body.innerHTML = html || '<tr><td colspan="5" class="text-tertiary">两侧抽样一致——无差异明细</td></tr>';
            }
            var colHtml = '';
            (d.columnSummary || []).forEach(function (c) {
                colHtml += '<tr><td><b>' + esc(c && c.column) + '</b></td><td>' + (c && c.mismatchCount || 0) + '</td></tr>';
            });
            if (colBody) {
                colBody.innerHTML = colHtml || '<tr><td colspan="2" class="text-tertiary">无值不一致——按列汇总为空</td></tr>';
            }
            growl('抽样比对完成：' + (d.identical ? '一致' : '存在差异'), d.identical ? 'success' : 'warning');
            window.whSampleHistoryLoad();
        });
    };

    /** Wave237：比对历史查询参数（关键词复用表名输入框——空=全部；仅差异；最近 20 条） */
    function whSampleHistoryParams() {
        return {
            keyword: val('whSampleTable'),
            onlyDiff: val('whSampleHistoryOnlyDiff'),
            limit: '20'
        };
    }

    /** Wave237：抽样比对历史——加载并渲染（播报行 + 历史表：时间/源→目标表/排序列/抽样/对齐/一致/不一致/差异明细/结论） */
    window.whSampleHistoryLoad = function () {
        var pre = document.getElementById('whSampleHistoryLine');
        if (pre) {
            pre.textContent = '比对历史加载中…';
        }
        doPoster('/warehouse/sample-compare/history', whSampleHistoryParams(), function (response) {
            var line = document.getElementById('whSampleHistoryLine');
            var body = document.getElementById('whSampleHistoryBody');
            if (!response || !response.success) {
                var msg = '比对历史加载失败：' + ((response && response.message) || '未知错误');
                if (line) {
                    line.textContent = msg;
                }
                if (body) {
                    body.innerHTML = '<tr><td colspan="9" class="text-tertiary">' + esc(msg) + '</td></tr>';
                }
                return;
            }
            var d = response.data || {};
            if (line) {
                line.textContent = (d.summaryLine || '') + ' · 归档共 ' + (d.total || 0) + ' 条（一致 '
                    + (d.totalIdentical || 0) + ' · 有差异 ' + (d.totalDiff || 0) + '）';
            }
            var html = '';
            (d.records || []).forEach(function (r) {
                var identical = !!(r && r.identical);
                html += '<tr><td>' + esc(r && r.atText) + '</td><td>' + esc(r && r.sourceTable) + ' → '
                    + esc(r && r.targetTable) + '</td><td>' + esc(r && r.keyColumn) + '</td><td>'
                    + (r && r.sampleSize || 0) + '</td><td>' + (r && r.comparedRows || 0) + '</td><td>'
                    + (r && r.matchedRows || 0) + '</td><td>' + (r && r.mismatchRows || 0) + '</td><td>'
                    + (r && r.missingInSourceCount || 0) + ' / ' + (r && r.missingInTargetCount || 0) + ' / '
                    + (r && r.valueMismatchCount || 0) + '</td><td>'
                    + (identical
                        ? '<span class="badge" style="background:#28a745;">一致</span>'
                        : '<span class="badge" style="background:#d73a49;">有差异</span>')
                    + '</td></tr>';
            });
            if (body) {
                body.innerHTML = html || '<tr><td colspan="9" class="text-tertiary">比对历史为空——执行一次抽样比对后自动归档</td></tr>';
            }
        });
    };

    /** Wave237：抽样比对历史——导出 CSV（结果区展示 CSV 文本） */
    window.whSampleHistoryExport = function () {
        var pre = document.getElementById('whSampleHistoryExportResult');
        if (pre) {
            pre.textContent = '比对历史导出中…';
        }
        doPoster('/warehouse/sample-compare/history-export', whSampleHistoryParams(), function (response) {
            var out = document.getElementById('whSampleHistoryExportResult');
            if (!response || !response.success) {
                var msg = '历史导出失败：' + ((response && response.message) || '未知错误');
                if (out) {
                    out.textContent = msg;
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (out) {
                out.textContent = (d.summaryLine || '') + '\n' + (d.csv || '');
            }
            growl('比对历史已导出（' + (d.rowCount || 0) + ' 条）', 'success');
        });
    };

    /** Wave236：行级抽样比对——导出差异明细 CSV（结果区展示 CSV 文本） */
    window.whSampleCompareExport = function () {
        var pre = document.getElementById('whSampleExportResult');
        if (pre) {
            pre.textContent = '差异明细导出中…';
        }
        doPoster('/warehouse/sample-compare/export', whSampleParams(), function (response) {
            var out = document.getElementById('whSampleExportResult');
            if (!response || !response.success) {
                var msg = '差异导出失败：' + ((response && response.message) || '未知错误');
                if (out) {
                    out.textContent = msg;
                }
                growl(msg, 'danger');
                return;
            }
            var d = response.data || {};
            if (out) {
                out.textContent = (d.summaryLine || '') + '\n' + (d.csv || '');
            }
            growl('差异明细已导出（' + (d.rowCount || 0) + ' 行）', 'success');
        });
    };

    function fmtTime(ms) {
        if (!ms) {
            return '—';
        }
        var d = new Date(ms);
        function pad(n) {
            return n < 10 ? '0' + n : '' + n;
        }
        return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
            + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }

    // 页面初始化
    document.addEventListener('DOMContentLoaded', function () {
        window.whLoadLandscape();
        window.whNotifyHub();
        window.whNotifyCenterLoad();
        window.whNotifyChannelOverview();
        window.whTrackerLoad();
        window.whTrackerScheduleLoad();
        window.whTrackerNotifyLoad();
        window.whLoadLayers();
        window.whSqlScheduleLoad();
        window.whSqlLineageSnapshot();
        window.whLoadModels();
        window.whLoadQualityTemplates();
        window.whLoadQualityBindings();
        window.whLoadQualityReports();
        window.whQualityAlertConfigLoad();
        window.whQualityAlertLoad();
        window.whQualityNotifyLoad();
        window.whQualityTrendLoad();
        window.whLoadMetrics();
        window.whLoadMetricHistory();
        window.whLoadScd2Materials();
        window.whLoadScd2History();
        window.whLoadIngestMonitors();
        window.whLoadIngestHistory();
        window.whLoadIngestNotifications();
        window.whSampleHistoryLoad();
        var searchInput = document.getElementById('whSearchKey');
        if (searchInput) {
            searchInput.addEventListener('keydown', function (e) {
                if (e.key === 'Enter') {
                    window.whLoadModels();
                }
            });
        }
    });
})();
