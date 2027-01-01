/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
/* Wave200：数仓分层管理页——四层定义 + 模型登记/查询/删除（doPoster 调四端点） */
/* Wave208：数据质量区块——绑定管理 + 模型级/全量运行 + 报告历史（定时轮询对接巡检） */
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
                if (b.enumValues) {
                    detail += (detail ? ' · ' : '') + '枚举 ' + b.enumValues;
                }
                if (b.baseline) {
                    detail += (detail ? ' · ' : '') + '基线 ' + b.baseline;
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
        window.whLoadLayers();
        window.whLoadModels();
        window.whLoadQualityTemplates();
        window.whLoadQualityBindings();
        window.whLoadQualityReports();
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
