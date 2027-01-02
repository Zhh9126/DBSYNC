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
    // Wave100：服务端批量重推的进度轮询定时器（批次进行中禁止重复提交）
    var frBatchTimer = null;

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
        // Wave100：一键批量重推改走服务端批量（POST /monitor/syncBatch 一次提交全部
        // 失败行，服务端单线程串行重推，进度轮询 /monitor/syncBatchProgress——替代
        // Wave89 前端逐行串行 HTTP：每行一个往返、浏览器侧阻塞、关页即失进度）
        // Wave101：新增「历史批次」入口（完成批次快照落 LOG 存储，重启后仍可查）
        var html = '<div style="display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:6px;">'
            + '<span class="text-tertiary" style="font-size:12px;">共 ' + failReplayRows.length + ' 行失败（服务端批量重推，可实时查看进度）</span>'
            + '<button type="button" class="btn btn-primary btn-sm" id="frReplayAllBtn" onclick="window.frReplayAll()"'
            + ' title="服务端串行重推全部失败行（提交后实时显示进度，关闭页面不影响执行；完成后自动刷新明细失败数）"><i class="fa fa-repeat"></i> 一键重推全部</button>'
            + '<button type="button" class="btn btn-default btn-sm" onclick="window.frShowHistory()"'
            + ' title="查看批量重推历史批次（完成时快照落库，服务重启后仍可查询）"><i class="fa fa-history"></i> 历史批次</button>'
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
                // Wave100：关闭弹窗即停止进度轮询（服务端批次继续执行不受影响）
                if (frBatchTimer) {
                    window.clearInterval(frBatchTimer);
                    frBatchTimer = null;
                }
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
            // Wave110：任务级进度聚合（本地聚合 sliceProgressMap，与后端 taskProgress 同口径）
            var totalTables = Object.keys(sliceProgressMap).length;
            var doneTables = 0;
            var running = 0;
            var finished = 0;
            var slicedTables = 0;
            var totalSlices = 0;
            var doneSlices = 0;
            Object.keys(sliceProgressMap).forEach(function (key) {
                var item = sliceProgressMap[key];
                if (!item) {
                    return;
                }
                if (item.done) {
                    doneTables++;
                }
                if (!item.sliced) {
                    return;
                }
                slicedTables++;
                var done = Number(item.doneSlices) || 0;
                var total = Number(item.totalSlices) || 0;
                totalSlices += total;
                doneSlices += done;
                if (total > 0 && done >= total) {
                    finished++;
                } else {
                    running++;
                }
            });
            // 进度百分比：分片口径优先（更细），无分片表用表级口径
            var percent = slicedTables > 0 && totalSlices > 0
                ? Math.floor(doneSlices * 100 / totalSlices)
                : (totalTables > 0 ? Math.floor(doneTables * 100 / totalTables) : 0);
            var progressHtml = '<div style="margin:4px 0 6px;">'
                + '<div style="display:flex;align-items:center;gap:8px;">'
                + '<div style="flex:1;height:8px;border-radius:4px;background:#e5e7eb;overflow:hidden;">'
                + '<div style="width:' + Math.min(100, percent) + '%;height:100%;border-radius:4px;'
                + (percent >= 100 ? 'background:#16a34a;' : 'background:#2563eb;') + '"></div></div>'
                + '<span class="text-tertiary" style="font-size:12px;white-space:nowrap;">' + percent + '%</span></div>'
                + '<span class="text-tertiary" style="font-size:12px;">任务整体：'
                + doneTables + '/' + totalTables + ' 张表完成'
                + (slicedTables > 0 ? '，分片 ' + doneSlices + '/' + totalSlices : '')
                + '</span></div>';
            if (running > 0) {
                bar.innerHTML = progressHtml
                    + '<i class="fa fa-refresh fa-spin" aria-hidden="true"></i> 分片迁移进行中：'
                    + slicedTables + ' 个分片表，已完成 ' + finished + ' 个（每 3 秒自动刷新进度）';
                bar.style.color = '';
            } else if (slicedTables > 0) {
                bar.innerHTML = progressHtml
                    + '<i class="fa fa-check-circle-o" aria-hidden="true"></i> 全部 '
                    + slicedTables + ' 个分片表已完成（分片断点与明细实时同源）';
                bar.style.color = '#16a34a';
            } else {
                bar.innerHTML = progressHtml
                    + '<i class="fa fa-info-circle" aria-hidden="true"></i> 本任务无分片表（串行迁移，进度见明细行状态）';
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

        // Wave114：结构对比入口（明细行「结构对比」按钮）——弹窗自选两侧连接器，
        // 表名/库名按行数据预填；对比结果分组展示差异（schemaDiff 接口）
        window.showSchemaDiff = function (detailId) {
            var row = migrationDetailCache[detailId] || {};
            showConfirm({
                title: '表结构对比（源表 vs 目标表）',
                icon: 'info',
                size: 'max',
                position: 'center',
                body: buildSchemaDiffFormHtml(row),
                confirmText: '关闭',
                showCancel: false,
                onConfirm: function () {
                }
            });
            // 弹窗渲染后初始化两侧连接器下拉（远程分页搜索）
            $('#sdSrcConn').dbSelect(buildRemotePagingSelectOptions({url: '/connector/search'}));
            $('#sdTgtConn').dbSelect(buildRemotePagingSelectOptions({url: '/connector/search'}));
        };

        /** Wave114：结构对比表单（两侧连接器/库/表，表名与库按行预填） */
        function buildSchemaDiffFormHtml(row) {
            var srcDb = row.sourceDatabase || '';
            var srcSchema = row.sourceSchema || '';
            var tgtDb = row.targetDatabase || '';
            var tgtSchema = row.targetSchema || '';
            function half(side, connId, dbVal, schemaVal, tableVal, tableLabel) {
                return '<div style="flex:1;min-width:260px;padding:10px;border:1px solid #e5e7eb;border-radius:6px;">'
                    + '<div class="form-item"><label class="form-label">连接器<strong class="text-primary">*</strong></label>'
                    + '<div class="form-control-area"><select id="' + connId + '" class="form-control"></select></div></div>'
                    + '<div class="form-item"><label class="form-label">库</label>'
                    + '<div class="form-control-area"><input type="text" class="form-control" id="' + side + 'Db" value="' + escapeHtml(dbVal) + '" placeholder="库名（可选）"/></div></div>'
                    + '<div class="form-item"><label class="form-label">Schema</label>'
                    + '<div class="form-control-area"><input type="text" class="form-control" id="' + side + 'Schema" value="' + escapeHtml(schemaVal) + '" placeholder="模式名（可选）"/></div></div>'
                    + '<div class="form-item"><label class="form-label">' + tableLabel + '<strong class="text-primary">*</strong></label>'
                    + '<div class="form-control-area"><input type="text" class="form-control" id="' + side + 'Table" value="' + escapeHtml(tableVal) + '"/></div></div>'
                    + '</div>';
            }

            return '<div id="sdForm">'
                + '<div style="display:flex;gap:12px;flex-wrap:wrap;margin-bottom:10px;">'
                + half('sdSrc', 'sdSrcConn', srcDb, srcSchema, row.sourceTable || '', '源表名')
                + half('sdTgt', 'sdTgtConn', tgtDb, tgtSchema, row.targetTable || '', '目标表名')
                + '</div>'
                + '<div style="margin-bottom:10px;">'
                + '<label class="form-label" style="cursor:pointer;font-size:12px;">'
                + '<input type="checkbox" id="sdBatchMode" onchange="document.getElementById(\'sdBatchArea\').style.display=this.checked?\'block\':\'none\'"/> 批量模式（一次对比多张表，每行「源表|目标表」，目标缺省同名）</label>'
                + '<div style="margin-top:6px;">'
                + '<button type="button" class="btn btn-default btn-sm" onclick="window.sdImportTaskPairs()"'
                + ' title="导入当前迁移任务的全部表组为表对（源表|目标表，自动勾选批量模式）——迁移任务 → 结构检查联动"><i class="fa fa-download"></i> 从任务导入表对</button>'
                + ' <label style="cursor:pointer;font-size:12px;margin-left:10px;" title="创建校验任务后立即启动对比执行（启动失败不影响创建，可到数据校验页手动启动）">'
                + '<input type="checkbox" id="sdAutoStart"/> 创建后自动启动</label>'
                + '</div>'
                + '<textarea id="sdBatchArea" class="form-control" rows="4" style="display:none;margin-top:6px;"'
                + ' placeholder="t_order|T_ORDER&#10;t_user|T_USER&#10;w118_a（目标同名）"></textarea>'
                + '<div class="form-item" style="margin-top:8px;"><label class="form-label" style="font-size:12px;">特征列清单（逗号分隔，供「特征列对比」用）</label>'
                + '<div class="form-control-area"><input type="text" class="form-control" id="sdColumns" placeholder="id, val, status（列名与库中实际大小写一致——Oracle 族大写）"/></div></div>'
                + '<div class="form-item" style="margin-top:8px;"><label class="form-label" style="font-size:12px;">抽样比对参数（排序列必填 · 行数缺省 100——供「抽样比对」用）</label>'
                + '<div class="form-control-area"><input type="text" class="form-control" id="sdSampleKey" placeholder="排序列（主键，如 id）" style="width:40%;"/>'
                + ' <input type="text" class="form-control" id="sdSampleSize" placeholder="抽样行数 100" style="width:25%;"/></div></div>'
                + '</div>'
                +                 '<div style="text-align:center;margin-bottom:10px;">'
                + '<button type="button" class="btn btn-primary btn-sm" onclick="window.runSchemaDiff()"><i class="fa fa-columns"></i> 开始对比</button>'
                + ' <button type="button" class="btn btn-primary btn-sm" onclick="window.runUnifiedCompare()"'
                + ' title="联合检查：一次调用同时做结构差异与行数一致性双维度检查（结构 + 行数联合摘要）"><i class="fa fa-check-double"></i> 联合检查</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.runValidateSuggest()"'
                + ' title="校验模式建议：按联合检查结果推荐数据校验同步任务的对比模式（全量逐行/抽样/健康抽查/不建议）"><i class="fa fa-lightbulb-o"></i> 校验建议</button>'
                + ' <button type="button" class="btn btn-primary btn-sm" onclick="window.createValidateTasksFromSuggest()"'
                + ' title="按建议一键创建数据校验任务：同模式表对合并为一个任务（全量逐行/抽样/健康抽查——不建议的表跳过）"><i class="fa fa-magic"></i> 一键建校验任务</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.runRowCountCompare()"'
                + ' title="两侧行数对比：批量表对逐表 COUNT 一致性（轻量数据校验——结构对比之后的自然验证层）"><i class="fa fa-balance-scale"></i> 行数对比</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.exportSchemaDiff()"'
                + ' title="导出批量对比结果为 CSV 文件（逐表差异摘要——列数/一致列/各差异计数/0 列标记）"><i class="fa fa-download"></i> 导出结构 CSV</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.exportRowCountCsv()"'
                + ' title="导出行数对比结果为 CSV 文件（逐表源/目标行数/差值/一致性）"><i class="fa fa-download"></i> 导出行数 CSV</button>'
                + ' <button type="button" class="btn btn-default bt + ' <button type="button" class="btn btn-default btn-sm" onclick="window.runSampleCompare()"'
                + ' title="抽样比对：两侧同排序列有序取前 N 行逐行逐列值比对（行缺失 + 列值差异明细——数据一致性抽样核对）"><i class="fa fa-crosshairs"></i> 抽样比对</button>n-sm" onclick="window.exportUnifiedCsv()"'
                + ' title="导出联合检查结果为 CSV 文件（逐表双维度摘要——结构/行数判定 + 差异明细计数）"><i class="fa fa-download"></i> 导出联合 CSV</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.runColumnProfile()"'
                + ' title="特征列对比：按列聚合特征核对源/目标（COUNT(*)/COUNT(col)/COUNT(DISTINCT col)/MIN/MAX 五特征——大数据量快速核对无需逐行比；数值语义判等防跨库型格式误报）"><i class="fa fa-bar-chart"></i> 特征列对比</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.sdImportColumns()"'
                + ' title="从最近一次结构对比结果导入两侧共有列清单（一致列 + 类型/主键/长度不一致列——仅单侧有的列排除），填入特征列清单输入框"><i class="fa fa-list-ol"></i> 导入列清单</button>'
                + ' <button type="button" class="btn btn-default btn-sm" onclick="window.exportColumnProfileCsv()"'
                + ' title="导出特征列对比结果为 CSV 文件（每列一行五特征摘要 + 不一致项中文名）"><i class="fa fa-download"></i> 导出特征列 CSV</button>'
                + '</div>'
                + '<div id="sdResult"></div>'
                + '</div>';
        }

        /** Wave130：已启动校验任务的执行摘要回流（2 秒轮询——运行中/已完成状态 + diff 计数） */
        function pollTaskSummary(taskId) {
            var timer = setInterval(function () {
                doPoster('/validate-sync/taskSummary', {taskId: taskId}, function (resp) {
                    var el = document.getElementById('sdExec-' + taskId);
                    if (!el) {
                        window.clearInterval(timer);
                        return;
                    }
                    if (!resp || !resp.success) {
                        return; // 查询失败保留当前显示，下轮重试
                    }
                    var s = resp.data || {};
                    if (!s.executed) {
                        el.innerHTML = '<i class="fa fa-refresh fa-spin"></i> 等待执行…';
                        return;
                    }
                    var done = s.stateText === '已完成';
                    el.innerHTML = done
                        ? '<span class="badge badge-success">已完成</span> 源 ' + (s.total != null ? s.total : '-')
                            + ' 行 / <b>差异 ' + (s.diff != null ? s.diff : '-') + '</b> 行'
                            + (Number(s.fixed) > 0 ? ' / 已修复 ' + s.fixed + ' 行' : '')
                        : '<i class="fa fa-refresh fa-spin"></i> ' + (s.stateText || '运行中')
                            + '：已比对 ' + (s.total != null ? s.total : '-') + ' 行';
                    if (done) {
                        window.clearInterval(timer);
                    }
                });
            }, 2000);
        }

        /** Wave127：按建议模式一键创建校验任务（同模式表对合并为一个任务，none 跳过） */
        window.createValidateTasksFromSuggest = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在按建议模式创建校验任务…</div>';
            }
            // 先取建议，再按模式分组创建（同模式表对合并为一个任务）
            doPoster('/database-sync/validateSuggest', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">获取校验建议失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                var items = Array.isArray(response.data) ? response.data : [];
                var groups = {};
                var skipped = 0;
                items.forEach(function (item) {
                    var mode = String(item.mode || 'none');
                    if (mode === 'none') {
                        skipped++;
                        return;
                    }
                    (groups[mode] = groups[mode] || []).push(item.sourceTable + '|' + item.targetTable);
                });
                var modes = Object.keys(groups);
                var autoStartEl = document.getElementById('sdAutoStart');
                var autoStart = autoStartEl && autoStartEl.checked ? '1' : '0';
                if (!modes.length) {
                    if (result) {
                        result.innerHTML = '<div class="text-warning" style="padding:12px;">全部表对均不建议创建校验任务（'
                            + skipped + ' 张表需先修复连接或结构）</div>';
                    }
                    return;
                }
                var created = [];
                var failed = [];
                var done = 0;
                var modeText = {full: '全量逐行', sample: '抽样校验', health: '健康抽查'};
                modes.forEach(function (mode) {
                    doPoster('/validate-sync/createFromSuggest', {
                        sourceConnectorId: srcConn,
                        sourceDatabase: $('#sdSrcDb').val() || '',
                        sourceSchema: $('#sdSrcSchema').val() || '',
                        targetConnectorId: tgtConn,
                        targetDatabase: $('#sdTgtDb').val() || '',
                        targetSchema: $('#sdTgtSchema').val() || '',
                        compareMode: mode,
                        tablePairs: groups[mode].join('\n'),
                        name: '校验建议-' + mode + '-' + groups[mode].length + '表',
                        autoStart: autoStart
                    }, function (resp) {
                        done++;
                        if (resp && resp.success) {
                            created.push('<div style="margin-top:4px;"><b>' + (modeText[mode] || mode) + '</b> ' + groups[mode].length + ' 表'
                                + '<span id="sdExec-' + resp.data + '" class="text-tertiary" style="font-size:12px;margin-left:6px;">' + (autoStart === '1' ? '<i class="fa fa-refresh fa-spin"></i> 启动中…' : '') + '</span>'
                                + '（任务 <b>' + resp.data + '</b>）</div>');
                            if (autoStart === '1') {
                                // Wave130：已启动任务回流执行摘要（2 秒轮询至完成）
                                pollTaskSummary(String(resp.data));
                            }
                        } else {
                            failed.push((modeText[mode] || mode) + '：' + ((resp && resp.message) || '未知错误'));
                        }
                        if (done === modes.length) {
                            var html = '<div style="padding:8px 0;">'
                                + '<div style="font-weight:600;">校验任务创建完成</div>'
                                + '<div class="text-success" style="font-size:12px;padding:4px 0;">成功：' + created.join('；') + '</div>';
                            if (failed.length) {
                                html += '<div class="text-danger" style="font-size:12px;">失败：' + escapeHtml(failed.join('；')) + '</div>';
                            }
                            if (skipped) {
                                html += '<div class="text-warning" style="font-size:12px;">跳过（不建议）：' + skipped + ' 张表</div>';
                            }
                            html += '<div class="text-tertiary" style="font-size:12px;">到【数据校验】页面查看并启动任务</div></div>';
                            if (result) {
                                result.innerHTML = html;
                            }
                            bootGrowl('已创建 ' + created.length + ' 个校验任务' + (autoStart === '1' ? '并启动' : '') + '（跳过 ' + skipped + ' 张不建议表）', 'success');
                        }
                    });
                });
            });
        };

        /** Wave126：校验模式建议（联合检查结果驱动 validate-sync 模式推荐） */
        window.runValidateSuggest = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在分析并生成校验模式建议…</div>';
            }
            doPoster('/database-sync/validateSuggest', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">校验模式建议失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                if (result) {
                    result.innerHTML = renderValidateSuggestResult(response.data || []);
                }
            });
        };

        /** Wave126：校验模式建议结果渲染（每表：模式徽章 + 原因） */
        function renderValidateSuggestResult(items) {
            var list = Array.isArray(items) ? items : [];
            var modeText = {full: '全量逐行', sample: '抽样校验', health: '健康抽查', none: '不建议'};
            var modeColor = {full: '#dc2626', sample: '#d97706', health: '#16a34a', none: '#6b7280'};
            var html = '<div class="text-tertiary" style="font-size:12px;margin-bottom:6px;">校验模式建议 ' + list.length + ' 张表'
                + '——按联合检查结果推荐「数据校验同步」任务的对比模式（full 逐行 / sample 抽样 / health 健康抽查 / none 先修复）</div>'
                + '<table class="table"><thead><tr><th>源表 → 目标表</th><th>建议模式</th><th>原因</th></tr></thead><tbody>';
            list.forEach(function (item) {
                var mode = String(item.mode || 'none');
                html += '<tr>'
                    + '<td>' + escapeHtml(String(item.sourceTable || '-')) + ' → ' + escapeHtml(String(item.targetTable || '-')) + '</td>'
                    + '<td><span class="badge" style="background:' + (modeColor[mode] || modeColor.none) + ';color:#fff;">'
                    + (modeText[mode] || mode) + '</span></td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + escapeHtml(String(item.reason || '')) + '</td>'
                    + '</tr>';
            });
            html += '</tbody></table>';
            return html;
        }

        /** Wave122：导出联合检查结果为 CSV（隐藏表单 POST 文件下载，带当前弹窗参数） */
        window.exportUnifiedCsv = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var f = document.createElement('form');
            f.method = 'post';
            f.style.display = 'none';
            f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/database-sync/unifiedExport';
            var fields = {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            };
            Object.keys(fields).forEach(function (k) {
                var input = document.createElement('input');
                input.type = 'hidden';
                input.name = k;
                input.value = fields[k] == null ? '' : fields[k];
                f.appendChild(input);
            });
            document.body.appendChild(f);
            f.submit();
            setTimeout(function () {
                if (f.parentNode) {
                    f.parentNode.removeChild(f);
                }
            }, 500);
        };

        /** Wave121：联合检查（结构差异 + 行数一致性双维度一次调用） */
        window.runUnifiedCompare = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在联合检查结构与行数…</div>';
            }
            doPoster('/database-sync/unifiedCompare', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">联合检查失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                if (result) {
                    result.innerHTML = renderUnifiedResult(response.data || {});
                }
            });
        };

        /** Wave121：联合检查结果渲染（汇总 + 每表双徽章：结构/行数 + 差异明细折叠行） */
        function renderUnifiedResult(data) {
            var items = Array.isArray(data.items) ? data.items : [];
            var html = '<div class="text-tertiary" style="font-size:12px;margin-bottom:6px;">联合检查 ' + (data.totalTables || items.length) + ' 张表：'
                + '结构差异 ' + (data.structureDiffCount != null ? data.structureDiffCount : '-')
                + ' / 行数不一致 ' + (data.rowsMismatchCount != null ? data.rowsMismatchCount : '-')
                + ' / 双维度全绿 ' + (data.bothOkCount != null ? data.bothOkCount : '-')
                + ' / 错误 ' + (data.errorCount != null ? data.errorCount : '-') + '</div>'
                + '<table class="table"><thead><tr><th>源表 → 目标表</th><th>结构</th><th>行数</th><th>明细</th></tr></thead><tbody>';
            items.forEach(function (item) {
                var structure = item.structure || {};
                var rows = item.rows || {};
                var structureCell = item.error ? '<span class="text-danger">失败</span>'
                    : (item.structureOk ? '<span class="badge badge-success">一致</span>'
                        : '<span class="badge badge-warning">差异</span>');
                var rowsCell = item.error ? '<span class="text-danger">失败</span>'
                    : (item.rowsOk ? '<span class="badge badge-success">' + (rows.sourceRows != null ? rows.sourceRows : '-') + ' = ' + (rows.targetRows != null ? rows.targetRows : '-') + '</span>'
                        : '<span class="badge badge-danger">' + (rows.sourceRows != null ? rows.sourceRows : '-') + ' / ' + (rows.targetRows != null ? rows.targetRows : '-') + '（差 ' + (rows.rowsDiff != null ? rows.rowsDiff : '-') + '）</span>');
                var detail = item.error ? escapeHtml(String(item.error))
                    : '仅源有 ' + ((structure.onlyInSource || []).length) + ' / 仅目标有 ' + ((structure.onlyInTarget || []).length)
                        + ' / 类型差异 ' + ((structure.typeMismatch || []).length) + ' / 主键差异 ' + ((structure.pkMismatch || []).length)
                        + ' / 一致列 ' + (structure.sameCount != null ? structure.sameCount : '-');
                html += '<tr>'
                    + '<td>' + escapeHtml(String(item.sourceTable || '-')) + ' → ' + escapeHtml(String(item.targetTable || '-')) + '</td>'
                    + '<td>' + structureCell + '</td>'
                    + '<td>' + rowsCell + '</td>'
                    + '<td class="text-tertiary" style="font-size:12px;">' + escapeHtml(detail) + '</td>'
                    + '</tr>';
            });
            html += '</tbody></table>';
            return html;
        }

        /** Wave120：导出行数对比结果为 CSV（隐藏表单 POST 文件下载，带当前弹窗参数） */
        window.exportRowCountCsv = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var f = document.createElement('form');
            f.method = 'post';
            f.style.display = 'none';
            f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/database-sync/rowCountExport';
            var fields = {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            };
            Object.keys(fields).forEach(function (k) {
                var input = document.createElement('input');
                input.type = 'hidden';
                input.name = k;
                input.value = fields[k] == null ? '' : fields[k];
                f.appendChild(input);
            });
            document.body.appendChild(f);
            f.submit();
            setTimeout(function () {
                if (f.parentNode) {
                    f.parentNode.removeChild(f);
                }
            }, 500);
        };

        /** Wave119：两侧行数对比（批量表对逐表 COUNT 一致性——轻量数据校验） */
        window.runRowCountCompare = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在统计两侧行数…</div>';
            }
            doPoster('/database-sync/rowCountCompare', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">行数对比失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                if (result) {
                    result.innerHTML = renderRowCountResult(response.data || []);
                }
            });
        };

        /** Wave119：行数对比结果渲染（每表：源行数/目标行数/差值/一致标记；单表错误降级） */
        function renderRowCountResult(items) {
            var list = Array.isArray(items) ? items : [];
            var html = '<div class="text-tertiary" style="font-size:12px;margin-bottom:6px;">行数对比 ' + list.length + ' 张表</div>'
                + '<table class="table"><thead><tr><th>源表</th><th>目标表</th><th>源行数</th><th>目标行数</th><th>差值</th><th>结果</th></tr></thead><tbody>';
            list.forEach(function (item) {
                var equalCell = item.error
                    ? '<span class="text-danger">失败：' + escapeHtml(String(item.error)) + '</span>'
                    : (item.equal ? '<span class="badge badge-success">一致</span>'
                        : '<span class="badge badge-danger">差 ' + (Number(item.diff) || 0) + '</span>');
                html += '<tr>'
                    + '<td>' + escapeHtml(String(item.sourceTable || '-')) + '</td>'
                    + '<td>' + escapeHtml(String(item.targetTable || '-')) + '</td>'
                    + '<td>' + (item.error ? '-' : (item.sourceCount != null ? item.sourceCount : '-')) + '</td>'
                    + '<td>' + (item.error ? '-' : (item.targetCount != null ? item.targetCount : '-')) + '</td>'
                    + '<td>' + (item.error ? '-' : (item.diff != null ? item.diff : '-')) + '</td>'
                    + '<td>' + equalCell + '</td>'
                    + '</tr>';
            });
            html += '</tbody></table>';
            return html;
        }

        /** Wave236：行级抽样比对（两侧同排序列有序前 N 行逐行逐列——行缺失 + 列值差异明细） */
        window.runSampleCompare = function () {
            var srcConn = $('#sdSrcConn').val();
            var tgtConn = $('#sdTgtConn').val();
            var srcTable = ($('#sdSrcTable').val() || '').trim();
            var tablePairs = srcTable;
            if ($('#sdBatchMode').is(':checked') || !srcTable) {
                tablePairs = ($('#sdBatchArea').val() || '').trim();
            }
            var keyColumn = ($('#sdSampleKey').val() || '').trim();
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对', 'warning');
                return;
            }
            if (!keyColumn) {
                bootGrowl('请填写排序列（抽样比对参数——主键列）', 'warning');
                return;
            }
            // 取第一表对（src|tgt 或同名）
            var firstLine = tablePairs.split('\n')[0].trim();
            var srcTableName = firstLine;
            var tgtTableName = firstLine;
            if (firstLine.indexOf('|') > 0) {
                var parts = firstLine.split('|');
                srcTableName = parts[0].trim();
                tgtTableName = parts[1].trim() || parts[0].trim();
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在抽样比对（'
                    + esc(srcTableName) + ' → ' + esc(tgtTableName) + '）…</div>';
            }
            doPoster('/warehouse/sample-compare/run', {
                sourceConnectorId: srcConn,
                targetConnectorId: tgtConn,
                table: srcTableName,
                sourceTable: srcTableName,
                targetTable: tgtTableName,
                keyColumn: keyColumn,
                sampleSize: ($('#sdSampleSize').val() || '').trim(),
                columns: ($('#sdColumns').val() || '').trim()
            }, function (response) {
                var result = document.getElementById('sdResult');
                if (!result) {
                    return;
                }
                if (!response || !response.success) {
                    result.innerHTML = '<div class="text-danger" style="padding:12px;">抽样比对失败'
                        + ((response && response.message) ? '：' + esc(response.message) : '') + '</div>';
                    return;
                }
                var d = response.data || {};
                var html = '<div class="alert ' + (d.mismatchRows > 0 || (d.missingInSource || []).length > 0
                    || (d.missingInTarget || []).length > 0 ? 'alert-warning' : 'alert-success') + '" style="margin:10px 0;">'
                    + '<b><i class="fa fa-crosshairs"></i> 抽样比对</b>（' + esc(d.sourceTable || d.table || '') + ' → ' + esc(d.targetTable || '') + '）<br/>'
                    + esc(d.summaryLine || '') + '</div>';
                var mm = d.valueMismatch || [];
                if (mm.length > 0) {
                    html += '<table class="table table-striped" style="font-size:12px;"><thead><tr>'
                        + '<th>排序列值</th><th>列</th><th>源值</th><th>目标值</th></tr></thead><tbody>';
                    mm.slice(0, 50).forEach(function (m) {
                        html += '<tr><td>' + esc(String(m.key)) + '</td><td>' + esc(m.column || '') + '</td>'
                            + '<td>' + esc(m.source == null ? 'NULL' : String(m.source)) + '</td>'
                            + '<td>' + esc(m.target == null ? 'NULL' : String(m.target)) + '</td></tr>';
                    });
                    html += '</tbody></table>';
                    if (mm.length > 50) {
                        html += '<div class="text-tertiary" style="font-size:12px;">仅展示前 50 条（共 ' + mm.length + ' 条）</div>';
                    }
                }
                var miss = [];
                (d.missingInSource || []).forEach(function (m) { miss.push('源缺失 key=' + m.key); });
                (d.missingInTarget || []).forEach(function (m) { miss.push('目标缺失 key=' + m.key); });
                if (miss.length > 0) {
                    html += '<div class="alert alert-danger" style="font-size:12px;">行缺失：' + esc(miss.slice(0, 10).join(' · ')) + '</div>';
                }
                result.innerHTML = html;
            });
        };

        /** Wave160：特征列对比（按列聚合特征核对源/目标——大数据量快速核对无需逐行比） */
        window.runColumnProfile = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            var columns = ($('#sdColumns').val() || '').trim();
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            if (!columns) {
                bootGrowl('请填写特征列清单（逗号分隔，如 id,val,status）', 'warning');
                return;
            }
            var result = document.getElementById('sdResult');
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在统计两侧列特征…</div>';
            }
            doPoster('/database-sync/columnProfile', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs,
                columns: columns
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">特征列对比失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                if (result) {
                    result.innerHTML = renderColumnProfileResult(response.data || []);
                }
            });
        };

        /** Wave160：特征列对比结果渲染（每列一行五特征并列 + 一致/不一致项中文名；单列错误降级） */
        function renderColumnProfileResult(items) {
            var list = Array.isArray(items) ? items : [];
            var okCount = 0;
            list.forEach(function (it) { if (it && it.equal) { okCount++; } });
            function feat(v) { return (v == null || v === '') ? '-' : escapeHtml(String(v)); }
            function trio(m) { return m ? (feat(m.cnt) + ' / ' + feat(m.nn) + ' / ' + feat(m.dis)) : '-'; }
            function duo(m) { return m ? (feat(m.mn) + ' / ' + feat(m.mx)) : '-'; }
            var html = '<div class="text-tertiary" style="font-size:12px;margin-bottom:6px;">特征列对比 ' + list.length + ' 列（一致 ' + okCount + ' / 差异 ' + (list.length - okCount) + '）</div>'
                + '<table class="table"><thead><tr><th>源表</th><th>目标表</th><th>列</th><th>源 行数/非空/去重</th><th>目标 行数/非空/去重</th><th>源 最小/最大</th><th>目标 最小/最大</th><th>结果</th></tr></thead><tbody>';
            list.forEach(function (item) {
                if (!item) { return; }
                var equalCell = item.error
                    ? '<span class="text-danger">失败：' + escapeHtml(String(item.error)) + '</span>'
                    : (item.equal ? '<span class="badge badge-success">一致</span>'
                        : '<span class="badge badge-danger">' + escapeHtml(String(item.mismatchText || '差异')) + '</span>');
                html += '<tr>'
                    + '<td>' + escapeHtml(String(item.sourceTable || '-')) + '</td>'
                    + '<td>' + escapeHtml(String(item.targetTable || '-')) + '</td>'
                    + '<td>' + escapeHtml(String(item.column || '-')) + '</td>'
                    + '<td>' + (item.error ? '-' : trio(item.source)) + '</td>'
                    + '<td>' + (item.error ? '-' : trio(item.target)) + '</td>'
                    + '<td>' + (item.error ? '-' : duo(item.source)) + '</td>'
                    + '<td>' + (item.error ? '-' : duo(item.target)) + '</td>'
                    + '<td>' + equalCell + '</td>'
                    + '</tr>';
            });
            html += '</tbody></table>';
            return html;
        }

        /** Wave161：从最近一次结构对比结果导入两侧共有列清单（免手敲列名） */
        window.sdImportColumns = function () {
            var cached = window.__sdLastDiff;
            if (!cached || (Array.isArray(cached) && !cached.length)) {
                bootGrowl('请先执行结构对比（或联合检查），再导入列清单', 'warning');
                return;
            }
            var data = cached;
            if (Array.isArray(cached)) {
                // 批量结果：取第一个无 error 的表（提示用户批量场景列清单按单表导入）
                for (var i = 0; i < cached.length; i++) {
                    if (cached[i] && !cached[i].error && (cached[i].sourceCount != null || cached[i].targetCount != null)) {
                        data = cached[i];
                        if (i > 0) {
                            bootGrowl('批量结果按第 ' + (i + 1) + ' 张表导入列清单（' + (cached[i].sourceTable || '-') + '）', 'info');
                        }
                        break;
                    }
                }
            }
            if (!data || Array.isArray(data)) {
                bootGrowl('对比结果中无可导入的表数据', 'warning');
                return;
            }
            var names = [];
            (data.sameColumns || []).forEach(function (n) { names.push(String(n)); });
            ['typeMismatch', 'pkMismatch', 'sizeMismatch'].forEach(function (g) {
                (data[g] || []).forEach(function (it) { names.push(String(it && it.name)); });
            });
            if (!names.length) {
                bootGrowl('对比结果中没有两侧共有列（仅单侧有列——请核对表名或连接器）', 'warning');
                return;
            }
            var input = document.getElementById('sdColumns');
            if (input) {
                input.value = names.join(', ');
            }
            bootGrowl('已导入 ' + names.length + ' 个共有列（含 ' + (data.sameCount != null ? data.sameCount : '-') + ' 个一致列）', 'success');
        };

        /** Wave160：导出特征列对比结果为 CSV（隐藏表单 POST 文件下载，带当前弹窗参数） */
        window.exportColumnProfileCsv = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            var columns = ($('#sdColumns').val() || '').trim();
            if (!srcConn || !tgtConn || !tablePairs || !columns) {
                bootGrowl('请选择两侧连接器并填写表对与特征列清单', 'warning');
                return;
            }
            var f = document.createElement('form');
            f.method = 'post';
            f.style.display = 'none';
            f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/database-sync/columnProfileExport';
            var fields = {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs,
                columns: columns
            };
            Object.keys(fields).forEach(function (k) {
                var input = document.createElement('input');
                input.type = 'hidden';
                input.name = k;
                input.value = fields[k] == null ? '' : fields[k];
                f.appendChild(input);
            });
            document.body.appendChild(f);
            f.submit();
            setTimeout(function () {
                if (f.parentNode) {
                    f.parentNode.removeChild(f);
                }
            }, 500);
        };

        /** Wave118：从当前迁移任务导入表组为批量表对（任务 → 结构检查联动） */
        window.sdImportTaskPairs = function () {
            var taskId = currentTaskId;
            if (!taskId) {
                bootGrowl('未找到当前任务', 'warning');
                return;
            }
            doPoster('/database-sync/schemaDiffTaskPairs', {taskId: taskId}, function (response) {
                if (!response || !response.success) {
                    bootGrowl('导入表对失败：' + ((response && response.message) || '未知错误'), 'danger');
                    return;
                }
                var pairs = Array.isArray(response.data) ? response.data : [];
                if (!pairs.length) {
                    bootGrowl('当前任务没有表组（先在任务中添加表映射）', 'warning');
                    return;
                }
                var batch = document.getElementById('sdBatchArea');
                var mode = document.getElementById('sdBatchMode');
                if (mode && !mode.checked) {
                    mode.checked = true;
                }
                if (batch) {
                    batch.style.display = 'block';
                    batch.value = pairs.join('\n');
                }
                bootGrowl('已导入 ' + pairs.length + ' 个表对（任务表组）', 'success');
            });
        };

        /** Wave117：导出批量结构对比结果为 CSV（隐藏表单 POST 文件下载，带当前弹窗参数） */
        window.exportSchemaDiff = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (!isBatch) {
                var srcTable = $('#sdSrcTable').val() || '';
                var tgtTable = $('#sdTgtTable').val() || '';
                if (srcTable && tgtTable) {
                    tablePairs = srcTable + '|' + tgtTable;
                } else if (srcTable) {
                    tablePairs = srcTable;
                }
            }
            if (!srcConn || !tgtConn || !tablePairs) {
                bootGrowl('请选择两侧连接器并填写表对（批量模式填多表对）', 'warning');
                return;
            }
            var f = document.createElement('form');
            f.method = 'post';
            f.style.display = 'none';
            f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/database-sync/schemaDiffExport';
            var fields = {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                tablePairs: tablePairs
            };
            Object.keys(fields).forEach(function (k) {
                var input = document.createElement('input');
                input.type = 'hidden';
                input.name = k;
                input.value = fields[k] == null ? '' : fields[k];
                f.appendChild(input);
            });
            document.body.appendChild(f);
            f.submit();
            setTimeout(function () {
                if (f.parentNode) {
                    f.parentNode.removeChild(f);
                }
            }, 500);
        };

        /** Wave114：执行结构对比并渲染差异结果；Wave115：批量模式（textarea 多表对）走批量接口 */
        window.runSchemaDiff = function () {
            var srcApi = $('#sdSrcConn').data('dbSelect');
            var tgtApi = $('#sdTgtConn').data('dbSelect');
            var srcConn = srcApi && srcApi.getValues ? (srcApi.getValues()[0] || '') : ($('#sdSrcConn').val() || '');
            var tgtConn = tgtApi && tgtApi.getValues ? (tgtApi.getValues()[0] || '') : ($('#sdTgtConn').val() || '');
            var result = document.getElementById('sdResult');
            if (!srcConn || !tgtConn) {
                bootGrowl('请选择两侧连接器', 'warning');
                return;
            }
            var batchMode = document.getElementById('sdBatchMode');
            var isBatch = batchMode && batchMode.checked;
            var tablePairs = isBatch ? ($('#sdBatchArea').val() || '').trim() : '';
            if (isBatch && !tablePairs) {
                bootGrowl('批量模式请填写表对（每行「源表|目标表」）', 'warning');
                return;
            }
            var srcTable = $('#sdSrcTable').val() || '';
            var tgtTable = $('#sdTgtTable').val() || '';
            if (!isBatch && (!srcTable || !tgtTable)) {
                bootGrowl('请填写两侧表名', 'warning');
                return;
            }
            if (result) {
                result.innerHTML = '<div class="text-center" style="padding:12px;"><i class="fa fa-refresh fa-spin"></i> 正在比对两侧结构…</div>';
            }
            if (isBatch) {
                doPoster('/database-sync/schemaDiffBatch', {
                    sourceConnectorId: srcConn,
                    sourceDatabase: $('#sdSrcDb').val() || '',
                    sourceSchema: $('#sdSrcSchema').val() || '',
                    targetConnectorId: tgtConn,
                    targetDatabase: $('#sdTgtDb').val() || '',
                    targetSchema: $('#sdTgtSchema').val() || '',
                    tablePairs: tablePairs
                }, function (response) {
                    if (!response || !response.success) {
                        if (result) {
                            result.innerHTML = '<div class="text-danger" style="padding:12px;">批量结构对比失败'
                                + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                        }
                        return;
                    }
                    window.__sdLastDiff = response.data || [];
                    if (result) {
                        result.innerHTML = renderSchemaDiffBatchResult(response.data || []);
                    }
                });
                return;
            }
            doPoster('/database-sync/schemaDiff', {
                sourceConnectorId: srcConn,
                sourceDatabase: $('#sdSrcDb').val() || '',
                sourceSchema: $('#sdSrcSchema').val() || '',
                sourceTable: srcTable,
                targetConnectorId: tgtConn,
                targetDatabase: $('#sdTgtDb').val() || '',
                targetSchema: $('#sdTgtSchema').val() || '',
                targetTable: tgtTable
            }, function (response) {
                if (!response || !response.success) {
                    if (result) {
                        result.innerHTML = '<div class="text-danger" style="padding:12px;">结构对比失败'
                            + escapeHtml(response && response.message ? '：' + response.message : '') + '</div>';
                    }
                    return;
                }
                window.__sdLastDiff = response.data || {};
                if (result) {
                    result.innerHTML = renderSchemaDiffResult(response.data || {});
                }
            });
        };

        /** Wave115：批量结构对比结果渲染（每表一段：汇总行 + 差异分组；单表错误项降级展示） */
        function renderSchemaDiffBatchResult(items) {
            var list = Array.isArray(items) ? items : [];
            var html = '<div class="text-tertiary" style="font-size:12px;margin-bottom:6px;">批量对比 ' + list.length + ' 张表</div>';
            list.forEach(function (item, i) {
                html += '<div style="margin-top:10px;border-top:1px solid #e5e7eb;padding-top:8px;">'
                    + '<div style="font-weight:600;">#' + (i + 1) + ' '
                    + escapeHtml(String(item.sourceTable || '-')) + ' → ' + escapeHtml(String(item.targetTable || '-'));
                if (item.error) {
                    html += ' <span class="text-danger" style="font-weight:400;">（对比失败：' + escapeHtml(String(item.error)) + '）</span></div></div>';
                    return;
                }
                html += ' <span class="text-tertiary" style="font-weight:400;font-size:12px;">源 '
                    + (item.sourceCount != null ? item.sourceCount : '-') + ' 列 / 目标 '
                    + (item.targetCount != null ? item.targetCount : '-') + ' 列 / 一致 '
                    + (item.sameCount != null ? item.sameCount : '-') + ' 列</span></div>';
                html += renderSchemaDiffEmptyHint(item);
                html += renderSchemaDiffGroups(item);
                html += '</div>';
            });
            return html;
        }

        /** Wave114：差异结果渲染（头部汇总 + 分组：仅源有/仅目标有/类型/主键/长度不一致/一致列） */
        function renderSchemaDiffResult(data) {
            return '<div class="text-tertiary" style="font-size:12px;">'
                + escapeHtml(String(data.sourceTable || '-')) + ' → ' + escapeHtml(String(data.targetTable || '-'))
                + '：源 ' + (data.sourceCount != null ? data.sourceCount : '-') + ' 列 / 目标 '
                + (data.targetCount != null ? data.targetCount : '-') + ' 列 / 一致 '
                + (data.sameCount != null ? data.sameCount : '-') + ' 列</div>'
                + renderSchemaDiffEmptyHint(data)
                + renderSchemaDiffGroups(data);
        }

        /** Wave116：0 列显式提示（表不存在或无列——避免 0/0 差异被误读为完全一致） */
        function renderSchemaDiffEmptyHint(data) {
            var hints = [];
            if (data && data.sourceEmpty) {
                hints.push('源表不存在或无列（0 列）');
            }
            if (data && data.targetEmpty) {
                hints.push('目标表不存在或无列（0 列）');
            }
            if (!hints.length) {
                return '';
            }
            return '<div class="text-warning" style="font-size:12px;padding:4px 0;">'
                + '<i class="fa fa-exclamation-triangle"></i> ' + escapeHtml(hints.join('；'))
                + '——两侧 0 列不代表结构一致，请确认表名与连接器</div>';
        }

        /** Wave115：差异分组渲染（单表与批量共用）：仅源有/仅目标有/类型/主键/长度不一致/一致列 */
        function renderSchemaDiffGroups(data) {
            function group(title, items, color, renderCell) {
                var list = Array.isArray(items) ? items : [];
                var html = '<div style="margin-top:10px;">'
                    + '<div style="font-weight:600;color:' + color + ';">' + escapeHtml(title) + '（' + list.length + '）</div>';
                if (list.length) {
                    html += '<table class="table"><thead><tr><th>列名</th><th>源</th><th>目标</th></tr></thead><tbody>';
                    list.forEach(function (item) {
                        html += '<tr>' + renderCell(item) + '</tr>';
                    });
                    html += '</tbody></table>';
                } else {
                    html += '<div class="text-gray-400" style="font-size:12px;padding:4px 0;">无差异</div>';
                }
                html += '</div>';
                return html;
            }

            return group('仅源有', data.onlyInSource, '#dc2626', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td>' + escapeHtml(item.type) + '</td><td>-</td>';
                })
                + group('仅目标有', data.onlyInTarget, '#dc2626', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td>-</td><td>' + escapeHtml(item.type) + '</td>';
                })
                + group('类型不一致', data.typeMismatch, '#d97706', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td>' + escapeHtml(item.type) + '</td><td>' + escapeHtml(item.targetType || '-') + '</td>';
                })
                + group('主键不一致', data.pkMismatch, '#d97706', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td>主键=' + (item.pk ? '是' : '否') + '</td><td>主键=' + (item.targetPk ? '是' : '否') + '</td>';
                })
                + group('长度不一致', data.sizeMismatch, '#d97706', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td>' + (item.columnSize != null ? item.columnSize : '-') + '</td><td>' + (item.targetColumnSize != null ? item.targetColumnSize : '-') + '</td>';
                })
                + group('完全一致', (data.sameColumns || []).map(function (name) {
                    return {name: name};
                }), '#16a34a', function (item) {
                    return '<td>' + escapeHtml(item.name) + '</td><td colspan="2" class="text-gray-400">一致</td>';
                });
        }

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

        // Wave100：一键批量重推改为服务端批量——POST /monitor/syncBatch 一次提交全部
        // 失败行（metaId 兜底任务级 + rowMetaIds 行级表级 Meta 对齐传入），服务端单线程
        // 串行重推并返回批次 ID；前端每 2 秒轮询 /monitor/syncBatchProgress 展示
        // 已重推/成功/失败/当前项，批次完成后重拉失败明细刷新弹窗并刷新明细 failTotal。
        // 服务端执行不依赖页面存活（关闭/刷新页面不影响重推继续）。
        window.frReplayAll = function () {
            if (!failReplayRows.length) {
                bootGrowl('当前没有可重推的失败行', 'warning');
                return;
            }
            if (frBatchTimer) {
                bootGrowl('批量重推正在进行中，请等待当前批次完成', 'warning');
                return;
            }
            var btn = document.getElementById('frReplayAllBtn');
            if (btn) {
                btn.disabled = true;
            }
            var items = failReplayRows.slice();
            var messageIds = items.map(function (r) { return r.id; }).join(',');
            var rowMetaIds = items.map(function (r) { return r.metaId || failReplayTaskId; }).join(',');
            doPoster('/monitor/syncBatch', {
                metaId: failReplayTaskId,
                messageIds: messageIds,
                rowMetaIds: rowMetaIds,
                migration: '1'
            }, function (response) {
                if (!response || !response.success) {
                    if (btn) {
                        btn.disabled = false;
                    }
                    bootGrowl('批量重推提交失败：' + ((response && response.message) || '未知错误'), 'danger');
                    return;
                }
                var batchId = response.data;
                var progress = document.getElementById('frReplayAllProgress');
                if (progress) {
                    progress.textContent = '批次已提交：' + batchId + '，正在排队执行…';
                }
                frPollBatchProgress(batchId, items.length, btn);
            });
        };

        // Wave100：批次进度轮询（2 秒一次；30 分钟兜底停止防悬挂）
        function frPollBatchProgress(batchId, fallbackTotal, btn) {
            var ticks = 0;
            frBatchTimer = setInterval(function () {
                ticks++;
                doPoster('/monitor/syncBatchProgress', {batchId: batchId}, function (response) {
                    var progress = document.getElementById('frReplayAllProgress');
                    if (!response || !response.success) {
                        window.clearInterval(frBatchTimer);
                        frBatchTimer = null;
                        if (btn) {
                            btn.disabled = false;
                        }
                        bootGrowl('批量重推进度查询中断：' + ((response && response.message) || '未知错误'), 'danger');
                        return;
                    }
                    var p = response.data || {};
                    var total = p.total || fallbackTotal;
                    var done = p.done || 0;
                    var ok = p.ok || 0;
                    var failed = p.failed || 0;
                    if (progress) {
                        progress.textContent = '已重推 ' + done + '/' + total
                            + '（成功 ' + ok + ' / 失败 ' + failed + '）'
                            + (p.current ? '，当前：' + p.current : '');
                    }
                    if (p.finished) {
                        window.clearInterval(frBatchTimer);
                        frBatchTimer = null;
                        if (btn) {
                            btn.disabled = false;
                        }
                        bootGrowl('批量重推完成：成功 ' + ok + ' 行 / 失败 ' + failed + ' 行',
                                ok > 0 ? 'success' : 'danger');
                        frReloadRows();
                        scheduleDetailRefresh();
                    }
                });
                if (ticks > 900) {
                    window.clearInterval(frBatchTimer);
                    frBatchTimer = null;
                    if (btn) {
                        btn.disabled = false;
                    }
                    bootGrowl('批量重推进度轮询超时停止（服务端仍在执行，可稍后重查）', 'warning');
                }
            }, 2000);
        }

        // Wave100：批次完成后重拉失败明细（服务端已删除成功行，重拉即最新状态）
        function frReloadRows() {
            if (!failReplayTaskId || !failReplayTableGroupId) {
                return;
            }
            doPoster('/database-sync/failRows', {taskId: failReplayTaskId, tableGroupId: failReplayTableGroupId, limit: '200'}, function (response) {
                if (!response || !response.success) {
                    return;
                }
                failReplayRows = Array.isArray(response.data) ? response.data : [];
                var body = document.getElementById('failReplayBody');
                if (body) {
                    body.innerHTML = frRenderBody();
                }
            });
        };

        // Wave109：导出全部历史批次为 CSV（隐藏表单 POST 文件下载，与审计日志导出同模式）
        // Wave111：筛选联动——onlyFailed（只导含失败批次）
        // Wave112：时间范围选择器（全部/最近 1 天/7 天/30 天——接口 startTime 参数联动）
        window.frExportHistory = function (onlyFailed, rangeDays) {
            var f = document.createElement('form');
            f.method = 'post';
            f.style.display = 'none';
            f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/monitor/syncBatchHistoryExport';
            var input = document.createElement('input');
            input.type = 'hidden';
            input.name = 'maxRows';
            input.value = '1000';
            f.appendChild(input);
            if (onlyFailed) {
                var flag = document.createElement('input');
                flag.type = 'hidden';
                flag.name = 'onlyFailed';
                flag.value = '1';
                f.appendChild(flag);
            }
            var days = Number(rangeDays) || 0;
            if (days > 0) {
                var start = document.createElement('input');
                start.type = 'hidden';
                start.name = 'startTime';
                start.value = String(Date.now() - days * 86400000);
                f.appendChild(start);
            }
            document.body.appendChild(f);
            f.submit();
            setTimeout(function () {
                if (f.parentNode) {
                    f.parentNode.removeChild(f);
                }
            }, 500);
        };

        // Wave101：历史批次弹窗（分页 10 条）——批次完成时统计快照落 LOG 存储
        // （type=replay_batch），服务重启后仍可查询；清空日志会连带清除
        window.frShowHistory = function (pageNum) {
            var page = pageNum || 1;
            var modal = showConfirm({
                title: '批量重推历史批次',
                icon: 'info',
                size: 'max',
                position: 'center',
                body: '<div id="frHistoryBody" class="text-center" style="padding:18px;">'
                    + '<i class="fa fa-refresh fa-spin"></i> 正在查询历史批次…</div>',
                confirmText: '关闭',
                showCancel: false,
                onConfirm: function () {
                }
            });
            // Wave108：并行取保留天数配置，头部提示联动展示（取不到不阻塞列表渲染）
            var retentionText = '';
            doPoster('/monitor/syncBatchRetentionDays', {}, function (ret) {
                var info = (ret && ret.success && ret.data) || null;
                if (info && info.retentionDays != null) {
                    retentionText = '；超 ' + info.retentionDays + ' 天的历史在提交批量重推时自动清理'
                        + (info.usingDefault ? '' : '（当前为自定义配置，默认 ' + (info.defaultDays || 30) + ' 天）');
                    var bodyEl = document.getElementById('frHistoryTip');
                    if (bodyEl) {
                        bodyEl.textContent = bodyEl.textContent + retentionText;
                    }
                }
            });
            doPoster('/monitor/syncBatchHistory', {pageNum: String(page), pageSize: '10'}, function (response) {
                var body = document.getElementById('frHistoryBody');
                if (!body) {
                    return;
                }
                if (!response || !response.success) {
                    body.innerHTML = '<div class="text-center text-gray-400" style="padding:18px;">历史批次查询失败'
                        + frEsc(response && response.message ? '：' + response.message : '') + '</div>';
                    return;
                }
                var paging = response.data || {};
                var rows = Array.isArray(paging.data) ? paging.data : [];
                var total = paging.total || 0;
                if (!rows.length) {
                    body.innerHTML = '<div class="text-center text-gray-400" style="padding:18px;">暂无历史批次'
                        + '<p style="font-size:12px;">（完成批量重推后自动记录' + retentionText
                        + '；清空系统日志会连带清除历史）</p></div>';
                    return;
                }
                var totalPages = Math.max(1, Math.ceil(total / 10));
                var html = '<div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:6px;flex-wrap:wrap;gap:6px;">'
                    + '<div class="text-tertiary" id="frHistoryTip" style="font-size:12px;">'
                    + '共 ' + total + ' 个批次（服务重启后仍可查询）' + retentionText + '</div>'
                    + '<div style="display:flex;gap:6px;align-items:center;">'
                    + '<select id="frExportRange" class="form-control" style="width:auto;height:28px;padding:2px 6px;font-size:12px;"'
                    + ' title="导出时间范围（按批次完成时间过滤）">'
                    + '<option value="0">全部时间</option>'
                    + '<option value="1">最近 1 天</option>'
                    + '<option value="7">最近 7 天</option>'
                    + '<option value="30">最近 30 天</option>'
                    + '</select>'
                    + '<button type="button" class="btn btn-default btn-sm" onclick="window.frExportHistory(false, document.getElementById(\'frExportRange\').value)"'
                    + ' title="导出当前时间范围内的历史批次为 CSV 文件（含批次统计与失败摘要）"><i class="fa fa-download"></i> 导出全部</button>'
                    + '<button type="button" class="btn btn-default btn-sm" onclick="window.frExportHistory(true, document.getElementById(\'frExportRange\').value)"'
                    + ' title="只导出当前时间范围内含失败行的批次（便于排查与归档失败记录）"><i class="fa fa-download"></i> 仅失败批次</button>'
                    + '</div></div>'
                    + '<table class="table"><thead><tr>'
                    + '<th style="width:180px;">批次 ID</th>'
                    + '<th style="width:70px;">总数</th><th style="width:70px;">成功</th><th style="width:70px;">失败</th>'
                    + '<th style="width:90px;">耗时</th><th>完成时间</th><th class="width30p">失败摘要（前 10 条）</th>'
                    + '</tr></thead><tbody>';
                rows.forEach(function (item) {
                    var errors = Array.isArray(item.errors) ? item.errors : [];
                    var errText = errors.length
                        ? errors.map(function (e) { return (e.messageId || '-') + '：' + (e.message || '-'); }).join('；')
                        : '-';
                    html += '<tr>'
                        + '<td>' + frEsc(item.batchId || '-') + '</td>'
                        + '<td>' + (item.total != null ? item.total : '-') + '</td>'
                        + '<td>' + (item.ok != null ? item.ok : '-') + '</td>'
                        + '<td' + ((Number(item.failed) || 0) > 0 ? ' class="text-danger"' : '') + '>'
                        + (item.failed != null ? item.failed : '-') + '</td>'
                        + '<td>' + (item.costMs != null ? item.costMs + 'ms' : '-') + '</td>'
                        + '<td>' + frEsc(formatDate(item.endTime || item.createTime || '')) + '</td>'
                        + '<td><div class="table-cell-scroll text-sm">' + frEsc(errText) + '</div></td>'
                        + '</tr>';
                });
                html += '</tbody></table><div class="text-center" style="margin-top:8px;">';
                if (page > 1) {
                    html += '<button type="button" class="btn btn-default btn-sm" onclick="window.frShowHistory(' + (page - 1) + ')">上一页</button> ';
                }
                html += '<span class="text-tertiary" style="font-size:12px;">第 ' + page + ' / ' + totalPages + ' 页</span>';
                if (page < totalPages) {
                    html += ' <button type="button" class="btn btn-default btn-sm" onclick="window.frShowHistory(' + (page + 1) + ')">下一页</button>';
                }
                html += '</div>';
                body.innerHTML = html;
            });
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
                    + '<button type="button" class="table-action-btn view" title="结构对比：比对源表与目标表列差异（仅源有/仅目标有/类型/主键/长度不一致）" onclick="window.showSchemaDiff(' + detailId.replace(/[^a-zA-Z0-9_-]/g, '') + ')"><i class="fa fa-columns"></i></button>'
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
