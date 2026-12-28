/**
 * 整库迁移结果详情页
 */
(function (window) {
    'use strict';

    var migrationDetailModal = null;

    function getTaskId() {
        var root = document.getElementById('databaseSyncerDetailPage');
        return root ? (root.getAttribute('data-task-id') || '') : '';
    }

    function formatSourceDb(row) {
        var db = row.sourceDatabase || '';
        var schema = row.sourceSchema || '';
        if (db && schema) {
            return escapeHtml(db) + ' / ' + escapeHtml(schema);
        }
        return escapeHtml(db || schema || '-');
    }

    function formatTargetDb(row) {
        var db = row.targetDatabase || '';
        var schema = row.targetSchema || '';
        if (db && schema) {
            return escapeHtml(db) + ' / ' + escapeHtml(schema);
        }
        return escapeHtml(db || schema || '-');
    }

    function formatFailTotal(fail) {
        var n = Number(fail) || 0;
        if (n > 0) {
            return '<span class="badge badge-error">' + n + '</span>';
        }
        return '<span class="badge badge-success">0</span>';
    }

    function formatPrimaryKey(primaryKey) {
        if (!primaryKey || typeof primaryKey !== 'object') {
            return '';
        }
        var pairs = [];
        Object.keys(primaryKey).forEach(function (name) {
            pairs.push(name + '=' + primaryKey[name]);
        });
        return pairs.join(',');
    }

    function parseMigrationDetailRows(row) {
        var typeCode = row.type || '';
        var content = row.content || '';
        var rows = [];

        if (content) {
            try {
                var detail = typeof content === 'string' ? JSON.parse(content) : content;
                if (detail && Array.isArray(detail.records)) {
                    detail.records.forEach(function (record) {
                        var key = record.identifier || formatPrimaryKey(record.primaryKey) || '-';
                        rows.push({
                            key: key,
                            error: record.error || '-'
                        });
                    });
                    return rows;
                }
            } catch (e) {
                // 兼容旧版文本格式
            }
        }

        if (typeCode === 'rowData') {
            if (!content) {
                return rows;
            }
            content.split('\n').forEach(function (line) {
                line = (line || '').trim();
                if (!line) {
                    return;
                }
                var errorIndex = line.indexOf(';error=');
                if (errorIndex >= 0) {
                    rows.push({
                        key: line.substring(0, errorIndex),
                        error: line.substring(errorIndex + 7)
                    });
                } else if (line.indexOf('error=') === 0) {
                    rows.push({ key: '-', error: line.substring(6) });
                } else {
                    rows.push({ key: '-', error: line });
                }
            });
            return rows;
        }

        rows.push({
            key: row.sourceTable || row.targetTable || '-',
            error: content || '迁移成功'
        });
        return rows;
    }

    function buildMigrationDetailBodyHtml(row) {
        var typeCode = row.type || '';
        var isRowData = typeCode === 'rowData';
        var keyHeader = isRowData ? '主键' : '表名';
        var detailRows = parseMigrationDetailRows(row);
        var bodyHtml = '';
        if (detailRows.length === 0) {
            bodyHtml = '<tr><td colspan="2" class="text-center text-gray-400">暂无错误详情</td></tr>';
        } else {
            detailRows.forEach(function (item) {
                var errorText = item.error || '-';
                bodyHtml += '<tr>'
                    + '<td class="min-w-300">' + escapeHtml(item.key || '-') + '</td>'
                    + '<td><div class="table-cell-scroll text-sm">'
                    + escapeHtml(errorText) + '</div></td>'
                    + '</tr>';
            });
        }
        return '<table class="table">'
            + '<thead><tr><th>' + escapeHtml(keyHeader) + '</th><th class="width60p">错误信息</th></tr></thead>'
            + '<tbody>' + bodyHtml + '</tbody>'
            + '</table>';
    }

    function closeMigrationDetailModal() {
        if (migrationDetailModal) {
            migrationDetailModal.close();
            migrationDetailModal = null;
        }
    }

    /**
     * Wave89：一键批量重推按钮 + 行数据带真实表级 Meta ID（failRows join 返回的 metaId，
     * 修复 Wave88 直接用 tableGroupId 导致 sync 查不到表级 Meta、落到空分表后「假成功」
     * ——不写入、不删除、不自减——的缺陷）。
     */
    var failReplayModal = null;
    var failReplayRows = [];
    var failReplayTaskId = '';
    var failReplayTableGroupId = '';

    function frEsc(v) {
        return String(v == null ? '' : v)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function frRenderBody() {
        if (!failReplayRows.length) {
            return '<div class="text-center" style="padding:18px;">'
                + '<p class="text-gray-400">未找到该表关联的失败明细</p>'
                + '<p class="text-gray-400" style="font-size:12px;">（可能已全部重推成功；链路级死信可到【智能运维 → 链路健康】处理）</p></div>';
        }
        // Wave89：一键批量重推（串行逐行，成功行内移除，完成后刷新明细 failTotal）
        var html = '<div style="display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:6px;">'
            + '<span class="text-tertiary" style="font-size:12px;">共 ' + failReplayRows.length + ' 行失败（重推成功后自动移除并刷新明细）</span>'
            + '<button type="button" class="btn btn-primary btn-sm" id="frReplayAllBtn" onclick="window.frReplayAll()"'
            + ' title="按顺序重推全部失败行（串行执行，成功后自动移除；完成后自动刷新明细失败数）"><i class="fa fa-repeat"></i> 一键重推全部</button>'
            + '<span class="text-tertiary" id="frReplayAllProgress" style="font-size:12px;"></span></div>'
            + '<table class="table"><thead><tr>'
            + '<th style="width:90px;">事件</th>'
            + '<th class="width60p">错误信息</th><th style="width:150px;">时间</th><th style="width:80px;">操作</th>'
            + '</tr></thead><tbody>';
        failReplayRows.forEach(function (item, idx) {
            html += '<tr id="fr-row-' + idx + '">'
                + '<td>' + frEsc(item.event || '-') + '</td>'
                + '<td><div class="table-cell-scroll text-sm">' + frEsc(item.error || '-') + '</div></td>'
                + '<td>' + frEsc(item.createTime || '-') + '</td>'
                + '<td><button type="button" class="table-action-btn view" title="重推该失败行到目标库"'
                + ' onclick="window.frReplay(' + idx + ')"><i class="fa fa-repeat"></i></button></td>'
                + '</tr>';
        });
        html += '</tbody></table>';
        return html;
    }

    function showFailReplayModal(row) {
        if (failReplayModal) {
            failReplayModal.close();
            failReplayModal = null;
        }
        failReplayRows = [];
        failReplayTaskId = row.taskId || '';
        failReplayTableGroupId = row.tableGroupId || '';
        var targetTable = row.targetTable || '';
        failReplayModal = showConfirm({
            title: '失败明细重推 · ' + (targetTable || '未知表'),
            icon: 'warning',
            size: 'max',
            position: 'center',
            body: '<div id="failReplayBody" class="text-center" style="padding:18px;">'
                + '<i class="fa fa-refresh fa-spin"></i> 正在查询失败明细…</div>',
            confirmText: '关闭',
            showCancel: false,
            onConfirm: function () {
                failReplayModal = null;
            }
        });
        if (!failReplayTaskId || !failReplayTableGroupId) {
            var body0 = document.getElementById('failReplayBody');
            if (body0) {
                body0.innerHTML = '<div class="text-center text-gray-400" style="padding:18px;">'
                    + '该明细行缺少任务 / 表映射信息，无法重推</div>';
            }
            return;
        }
        doPoster('/database-sync/failRows', {taskId: failReplayTaskId, tableGroupId: failReplayTableGroupId, limit: '200'}, function (response) {
            var body = document.getElementById('failReplayBody');
            if (!body) {
                return;
            }
            if (!response || !response.success) {
                body.innerHTML = '<div class="text-center text-gray-400" style="padding:18px;">失败明细查询失败'
                    + frEsc(response && response.message ? '：' + response.message : '') + '</div>';
                return;
            }
            failReplayRows = Array.isArray(response.data) ? response.data : [];
            body.innerHTML = frRenderBody();
        });
    }

    function showMigrationDetail(detailId, migrationDetailCache) {
        var row = migrationDetailCache[detailId];
        if (!row) {
            bootGrowl('未找到详情数据', 'warning');
            return;
        }

        var typeCode = row.type || '';
        var isRowData = typeCode === 'rowData';
        closeMigrationDetailModal();
        migrationDetailModal = showConfirm({
            title: isRowData ? '数据迁移详情' : '结构迁移详情',
            icon: 'info',
            size: 'max',
            position: 'center',
            body: buildMigrationDetailBodyHtml(row),
            confirmText: '关闭',
            showCancel: false,
            onConfirm: function () {
                migrationDetailModal = null;
            }
        });
    }

    /**
     * Wave83：任务分片进度（只读 /database-sync/sliceProgress）：每表分片总数 / 已完成分片数。
     * 按 源表->目标表 join 明细行；无分片的表显示串行状态。
     */
    /**
     * Wave86：分片进度徽标渲染（纯函数，供明细行与轮询就地更新共用）。
     */
    function renderSliceProgress(item) {
        if (item.sliced) {
            var done = Number(item.doneSlices) || 0;
            var total = Number(item.totalSlices) || 0;
            var cls = done >= total && total > 0 ? 'badge-success' : 'badge-info';
            return '<span class="badge ' + cls + '" title="断点页码 ' + escapeHtml(String(item.pageIndex == null ? '-' : item.pageIndex))
                + '，游标 ' + escapeHtml(String(item.cursor || '-')) + '">' + done + '/' + total + '</span>';
        }
        if (item.done) {
            return '<span class="badge badge-success">已完成</span>';
        }
        return '<span class="text-gray-400">串行</span>';
    }

    function loadSliceProgress(taskId, callback) {
        if (!taskId) {
            callback({});
            return;
        }
        doPoster('/database-sync/sliceProgress', {taskId: taskId}, function (response) {
            var map = {};
            if (response && response.success && Array.isArray(response.data)) {
                response.data.forEach(function (item) {
                    var key = (item.sourceTable || '') + '->' + (item.targetTable || '');
                    map[key] = item;
                });
            }
            callback(map);
        });
    }

    function formatSliceProgress(sliceMap, row) {
        var key = (row.sourceTable || '') + '->' + (row.targetTable || '');
        var item = sliceMap[key];
        if (!item) {
            return '<span class="text-gray-400">-</span>';
        }
        return '<span class="ds-slice-badge" data-slice-key="' + escapeHtml(key) + '">'
            + renderSliceProgress(item) + '</span>';
    }

    function initDatabaseSyncerDetailPage() {
        window.backIndexPage = function () {
            doLoader('/database-sync/list');
        };

        var currentTaskId = getTaskId();
        var migrationDetailCache = {};
        var $taskSelect = $('#detailTaskSelect');
        var defaultTaskId = currentTaskId || $taskSelect.attr('data-default-id') || '';
        var defaultTaskName = $taskSelect.attr('data-default-label') || defaultTaskId;

        $('#detailTaskSelect').dbSelect(buildRemotePagingSelectOptions({
            url: '/database-sync/search',
            defaultValue: defaultTaskId,
            defaultLabel: defaultTaskName,
            onSelect: function (selected) {
                var selectedId = Array.isArray(selected) ? (selected[0] || '') : (selected.value || selected);
                if (selectedId && selectedId !== currentTaskId) {
                    currentTaskId = selectedId;
                    doLoader('/database-sync/page/detail?id=' + currentTaskId);
                }
            }
        }));

        function getFilterValue(selector) {
            var api = $(selector).data('dbSelect');
            if (api && typeof api.getValues === 'function' && api.getValues().length > 0) {
                return api.getValues()[0] || '';
            }
            return $(selector).val() || '';
        }

        function buildSearchParams() {
            return {
                taskId: currentTaskId,
                detailType: getFilterValue('#detailTypeFilter'),
                detailStatus: getFilterValue('#detailStatusFilter')
            };
        }

        /**
         * Wave95：failTotal 变化高亮——查询前快照当前行失败数，渲染后对比，
         * 变化的单元格绿色闪烁 1.6s（重推 / 任务推进后即时可见）。
         */
        function snapshotFailTotals() {
            var map = {};
            document.querySelectorAll('#detail-result-table .ds-fail-cell').forEach(function (cell) {
                var tr = cell.closest('tr');
                var key = tr && tr.cells && tr.cells[1] ? tr.cells[1].innerText.trim() : null;
                if (key) {
                    map[key] = cell.getAttribute('data-fail-value');
                }
            });
            return map;
        }

        function flashFailTotalChanges(prevMap) {
            if (!prevMap) {
                return;
            }
            document.querySelectorAll('#detail-result-table .ds-fail-cell').forEach(function (cell) {
                var tr = cell.closest('tr');
                var key = tr && tr.cells && tr.cells[1] ? tr.cells[1].innerText.trim() : null;
                if (!key || !(key in prevMap)) {
                    return;
                }
                if (String(prevMap[key]) !== String(cell.getAttribute('data-fail-value'))) {
                    cell.style.transition = 'background-color 1.6s ease';
                    cell.style.backgroundColor = 'rgba(22, 163, 74, 0.35)';
                    setTimeout(function () {
                        cell.style.backgroundColor = 'transparent';
                    }, 1600);
                }
            });
        }

        function triggerSearch() {
            // Wave83：每次查询前刷新分片进度（任务可能正在运行）；Wave86：查询后恢复轮询
            // Wave95：failTotal 变化高亮（查询前快照，渲染后对比闪烁）
            var prevFailTotals = snapshotFailTotals();
            loadSliceProgress(currentTaskId, function (map) {
                sliceProgressMap = map;
                updateSliceBadges();
                scheduleSlicePolling();
            });
            resultPagination.doSearch(buildSearchParams(), 1);
            setTimeout(function () {
                flashFailTotalChanges(prevFailTotals);
            }, 400);
        }

        function initFilterSelect(selector) {
            $(selector).dbSelect({
                type: 'single',
                onSelect: function () {
                    triggerSearch();
                }
            });
        }

        initFilterSelect('#detailTypeFilter');
        initFilterSelect('#detailStatusFilter');

        // Wave83：分片进度数据（每次查询前刷新，与明细行 join）
        // Wave86：运行中任务自动轮询（3 秒）+ 状态提示条
        var sliceProgressMap = {};
        var slicePollTimer = null;

        function sliceBadgeCells() {
            return document.querySelectorAll('#detail-result-table .ds-slice-badge');
        }

        function updateSliceBadges() {
            Array.prototype.forEach.call(sliceBadgeCells(), function (cell) {
                var key = cell.getAttribute('data-slice-key');
                var item = sliceProgressMap[key];
                if (!item) {
                    return;
                }
                cell.innerHTML = renderSliceProgress(item);
            });
            updateSliceStatusBar();
        }

        function updateSliceStatusBar() {
            var bar = document.getElementById('detailSliceStatus');
            if (!bar) {
                return;
            }
            var running = 0;
            var finished = 0;
            var slicedTables = 0;
            Object.keys(sliceProgressMap).forEach(function (key) {
                var item = sliceProgressMap[key];
                if (!item || !item.sliced) {
                    return;
                }
                slicedTables++;
                var done = Number(item.doneSlices) || 0;
                var total = Number(item.totalSlices) || 0;
                if (total > 0 && done >= total) {
                    finished++;
                } else {
                    running++;
                }
            });
            if (running > 0) {
                bar.innerHTML = '<i class="fa fa-refresh fa-spin" aria-hidden="true"></i> 分片迁移进行中：'
                    + slicedTables + ' 个分片表，已完成 ' + finished + ' 个（每 3 秒自动刷新进度）';
                bar.style.color = '';
            } else if (slicedTables > 0) {
                bar.innerHTML = '<i class="fa fa-check-circle-o" aria-hidden="true"></i> 全部 '
                    + slicedTables + ' 个分片表已完成（分片断点与明细实时同源）';
                bar.style.color = '#16a34a';
            } else {
                bar.innerHTML = '<i class="fa fa-info-circle" aria-hidden="true"></i> 本任务无分片表（串行迁移，进度见明细行状态）';
                bar.style.color = '';
            }
        }

        function hasPendingSlices() {
            var pending = false;
            Object.keys(sliceProgressMap).forEach(function (key) {
                var item = sliceProgressMap[key];
                if (item && item.sliced
                        && (Number(item.totalSlices) || 0) > (Number(item.doneSlices) || 0)) {
                    pending = true;
                }
            });
            return pending;
        }

        function scheduleSlicePolling() {
            if (slicePollTimer) {
                clearTimeout(slicePollTimer);
                slicePollTimer = null;
            }
            if (!hasPendingSlices()) {
                updateSliceStatusBar();
                return;
            }
            slicePollTimer = setTimeout(function () {
                loadSliceProgress(currentTaskId, function (map) {
                    sliceProgressMap = map;
                    updateSliceBadges();
                    scheduleSlicePolling();
                });
            }, 3000);
        }

        function startSliceProgress() {
            loadSliceProgress(currentTaskId, function (map) {
                sliceProgressMap = map;
                updateSliceStatusBar();
                scheduleSlicePolling();
            });
        }

        startSliceProgress();

        var typeTextMap = {
            rowData: '数据迁移',
            tableSchema: '表结构'
        };
        var typeBadgeMap = {
            rowData: 'badge-primary',
            tableSchema: 'badge-info'
        };

        window.showMigrationDetail = function (detailId) {
            showMigrationDetail(detailId, migrationDetailCache);
        };

        // Wave87：失败明细重推入口（明细行 failTotal>0 的重推按钮）
        window.showFailReplay = function (detailId) {
            var row = migrationDetailCache[detailId];
            if (!row) {
                bootGrowl('未找到详情数据', 'warning');
                return;
            }
            showFailReplayModal(row);
        };

        // Wave89：重推后刷新明细（failTotal 与 Meta 自减同步落库，主动重拉消除显示时差）
        var detailRefreshTimer = null;

        function scheduleDetailRefresh() {
            if (detailRefreshTimer) {
                clearTimeout(detailRefreshTimer);
                detailRefreshTimer = null;
            }
            detailRefreshTimer = setTimeout(function () {
                detailRefreshTimer = null;
                triggerSearch();
            }, 600);
        }

        // Wave89：单行重推（闭包内定义以便成功后刷新明细行 failTotal；metaId 用行自带的表级 Meta ID）
        window.frReplay = function (idx) {
            var item = failReplayRows[idx];
            if (!item) {
                return;
            }
            doPoster('/monitor/sync', {metaId: item.metaId || failReplayTaskId, messageId: item.id, migration: '1'}, function (response) { 
                if (response && response.success) {
                    bootGrowl('重推成功：记录已重新写入目标库', 'success');
                    failReplayRows.splice(idx, 1);
                    var body = document.getElementById('failReplayBody');
                    if (body) {
                        body.innerHTML = frRenderBody();
                    }
                    scheduleDetailRefresh();
                } else {
                    bootGrowl('重推失败：' + ((response && response.message) || '未知错误'), 'danger');
                }
            });
        };

        // Wave89：一键批量重推（串行逐行执行，成功行内移除；失败的行移出队列继续，完成后
        // 刷新失败明细列表与明细行 failTotal——失败行仍会出现在重新拉取的列表中）
        window.frReplayAll = function () {
            if (!failReplayRows.length) {
                bootGrowl('当前没有可重推的失败行', 'warning');
                return;
            }
            var total = failReplayRows.length;
            var ok = 0;
            var failed = 0;
            var btn = document.getElementById('frReplayAllBtn');
            if (btn) {
                btn.disabled = true;
            }
            (function next() {
                if (!failReplayRows.length) {
                    if (btn) {
                        btn.disabled = false;
                    }
                    bootGrowl('批量重推完成：成功 ' + ok + ' 行 / 失败 ' + failed + ' 行',
                            ok > 0 ? 'success' : 'danger');
                    scheduleDetailRefresh();
                    return;
                }
                var item = failReplayRows[0];
            doPoster('/monitor/sync', {metaId: item.metaId || failReplayTaskId, messageId: item.id, migration: '1'}, function (response) {
                    if (response && response.success) {
                        ok++;
                    } else {
                        failed++;
                    }
                    failReplayRows.splice(0, 1);
                    var body = document.getElementById('failReplayBody');
                    if (body) {
                        body.innerHTML = frRenderBody();
                    }
                    var progress = document.getElementById('frReplayAllProgress');
                    if (progress) {
                        progress.textContent = (ok + failed) + '/' + total + (failed > 0 ? '（失败 ' + failed + '）' : '');
                    }
                    next();
                });
            })();
        };

        var resultPagination = new PaginationManager({
            requestUrl: '/database-sync/searchResult',
            tableBodySelector: '#detail-result-table',
            params: buildSearchParams(),
            pageSize: 10,
            customPageSize: true,
            customPageSizeItems: [5, 10, 20, 50, 100, 200],
            storageKey: 'database-sync-detail',
            renderRow: function (row, index) {
                var typeCode = row.type || '';
                var badgeClass = typeBadgeMap[typeCode] || 'badge-info';
                var typeText = typeTextMap[typeCode] || typeCode;
                var sourceTotal = row.sourceTotal;
                if (sourceTotal === undefined || sourceTotal === null || sourceTotal === '') {
                    sourceTotal = typeCode === 'rowData' ? '-' : '<span class="text-gray-400">-</span>';
                }
                var detailId = row.id != null ? String(row.id) : ('detail_' + index);
                migrationDetailCache[detailId] = {
                    type: typeCode,
                    taskId: currentTaskId,
                    tableGroupId: row.tableGroupId || '',
                    sourceTable: row.sourceTable || '',
                    targetTable: row.targetTable || '',
                    content: row.content || ''
                };
                return '<tr>'
                    + '<td>' + index + '</td>'
                    + '<td><span class="badge ' + badgeClass + '">' + escapeHtml(typeText) + '</span></td>'
                    + '<td>' + formatSourceDb(row) + '</td>'
                    + '<td>' + escapeHtml(row.sourceTable || '-') + '</td>'
                    + '<td>' + formatTargetDb(row) + '</td>'
                    + '<td>' + escapeHtml(row.targetTable || '-') + '</td>'
                    + '<td>' + sourceTotal + '</td>'
                    + '<td>' + (row.successTotal != null ? row.successTotal : '-') + '</td>'
                    + '<td class="ds-fail-cell" data-fail-value="' + escapeHtml(String(row.failTotal == null ? '' : row.failTotal)) + '">' + formatFailTotal(row.failTotal) + '</td>'
                    + '<td class="ds-slice-badge-cell">' + formatSliceProgress(sliceProgressMap, row) + '</td>'
                    + '<td>' + formatDate(row.updateTime || '') + '</td>'
                    + '<td><button type="button" class="table-action-btn view diff-detail-btn" title="查看详情" onclick="showMigrationDetail(\'' + detailId.replace(/'/g, '') + '\')"><i class="fa fa-eye"></i></button>'
                    + ((Number(row.failTotal) || 0) > 0
                        ? '<button type="button" class="table-action-btn view" title="查看失败明细并重推（链路健康死信重放）" onclick="window.showFailReplay(' + detailId.replace(/[^a-zA-Z0-9_-]/g, '') + ')"><i class="fa fa-repeat"></i></button>'
                        : '')
                    + '</td>'
                    + '</tr>';
            },
            emptyHtml: '<td colspan="12" class="text-center"><i class="fa fa-database empty-icon"></i>'
                + '<p class="empty-text">暂无迁移结果</p>'
                + '<p class="empty-description">任务执行完成后将在此展示各表迁移明细</p></td>'
        });
    }

    $(document).ready(initDatabaseSyncerDetailPage);
})(window);
