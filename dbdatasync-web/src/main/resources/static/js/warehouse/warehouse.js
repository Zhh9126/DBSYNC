/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
/* Wave200：数仓分层管理页——四层定义 + 模型登记/查询/删除（doPoster 调四端点） */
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
        });
    };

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

    // 页面初始化
    document.addEventListener('DOMContentLoaded', function () {
        window.whLoadLayers();
        window.whLoadModels();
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
