/*
 * DBDataSync · 操作审计查询中心（Wave38-C）
 * 聚合 ETL 运行历史与 SQL 工单留痕，按操作者/来源/时间窗过滤，复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        if (typeof escapeHtml === 'function') {
            return escapeHtml(s);
        }
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    var SOURCE_LABEL = {
        ETL: 'ETL 运行', SQL_TICKET: 'SQL 工单',
        LOGIN: '登录', CONFIG: '配置', CONNECTOR: '连接器', ROLLBACK: '回滚执行'
    };
    var SOURCE_BADGE = {
        ETL: 'badge-info', SQL_TICKET: 'badge-warning',
        LOGIN: 'badge-outline', CONFIG: 'badge-info', CONNECTOR: 'badge-info', ROLLBACK: 'badge-error'
    };
    var STATUS_LABEL = {
        SUCCESS: '成功', FAILED: '失败',
        PENDING: '待审批', APPROVED: '已通过', REJECTED: '已驳回',
        EXECUTED: '已执行', CANCELLED: '已取消'
    };
    var STATUS_BADGE = {
        SUCCESS: 'badge-success', FAILED: 'badge-error',
        PENDING: 'badge-warning', APPROVED: 'badge-info', REJECTED: 'badge-error',
        EXECUTED: 'badge-success', CANCELLED: 'badge-outline'
    };

    function badgeFor(map, v) {
        return map[v] || 'badge-outline';
    }

    function statusLabel(s) {
        return STATUS_LABEL[s] || s || '-';
    }

    function sourceLabel(s) {
        return SOURCE_LABEL[s] || s || '-';
    }

    function normalizeTime(v) {
        var s = v === null || v === undefined ? '' : String(v).trim();
        if (!s) {
            return '';
        }
        s = s.replace('T', ' ');
        if (s.length === 16) {
            s = s + ':00';
        }
        return s;
    }

    function render(list) {
        var body = el('alTable');
        if (!body) {
            return;
        }
        if (!list || !list.length) {
            body.innerHTML = '<tr><td colspan="7" class="list-placeholder-cell">暂无审计记录</td></tr>';
            return;
        }
        var html = '';
        list.forEach(function (e) {
            html += '<tr>'
                + '<td style="white-space:nowrap;font-size:12px;color:var(--label-2);">' + esc(e.time || '-') + '</td>'
                + '<td><span class="badge ' + badgeFor(SOURCE_BADGE, e.source) + '">' + esc(sourceLabel(e.source)) + '</span></td>'
                + '<td>' + esc(e.operator || '-') + '</td>'
                + '<td>' + esc(e.action || '-') + '</td>'
                + '<td><div class="font-medium">' + esc(e.targetName || e.id || '-') + '</div></td>'
                + '<td><span class="badge ' + badgeFor(STATUS_BADGE, e.status) + '">' + esc(statusLabel(e.status)) + '</span></td>'
                + '<td class="text-tertiary">' + esc(e.detail || '-') + '</td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    window.alQuery = function () {
        var params = {
            operator: el('alOperator') ? el('alOperator').value.trim() : '',
            action: el('alAction') ? el('alAction').value.trim() : '',
            source: el('alSource') ? el('alSource').value : '',
            status: el('alStatus') ? el('alStatus').value : '',
            order: el('alOrder') ? el('alOrder').value : '',
            beginTime: normalizeTime(el('alBegin') ? el('alBegin').value : ''),
            endTime: normalizeTime(el('alEnd') ? el('alEnd').value : '')
        };
        saveAlOrder();
        doPoster('/audit-log/query', params, function (res) {
            if (res && res.success) {
                render(res.data || []);
            } else {
                render([]);
            }
            window.alLoadStats();
        });
    };

    /* Wave58-A：统计摘要（随当前筛选条件聚合：总数 / 来源分布 / 状态分布 / 操作者 Top10 / 最近 7 天） */
    function renderStats(st) {
        var box = el('alStats');
        if (!box) {
            return;
        }
        if (!st) {
            box.textContent = '暂无统计数据';
            return;
        }
        var html = '<div style="margin-bottom:6px;">共 <b>' + esc(st.total != null ? st.total : 0) + '</b> 条';
        var byStatus = st.byStatus || [];
        if (byStatus.length) {
            html += ' · ';
            byStatus.forEach(function (s, i) {
                if (i > 0) {
                    html += ' / ';
                }
                html += esc(s.label || s.key) + ' <b>' + esc(s.count) + '</b>';
            });
        }
        html += '</div>';
        var bySource = st.bySource || [];
        if (bySource.length) {
            html += '<div style="margin-bottom:6px;">来源：';
            bySource.forEach(function (s) {
                html += '<span class="badge badge-outline" style="margin-right:6px;">'
                    + esc(s.label || s.key) + ' ' + esc(s.count) + '</span>';
            });
            html += '</div>';
        }
        var topOps = st.topOperators || [];
        if (topOps.length) {
            html += '<div>操作者 Top' + topOps.length + '：';
            topOps.forEach(function (o) {
                html += '<span class="badge badge-outline" style="margin-right:6px;">'
                    + esc(o.operator) + ' ' + esc(o.count) + '</span>';
            });
            html += '</div>';
        }
        var byDay = st.byDay || [];
        if (byDay.length) {
            html += '<div style="margin-top:6px;">最近日期：';
            byDay.forEach(function (d) {
                html += '<span class="badge badge-outline" style="margin-right:6px;">'
                    + esc(d.date) + ' ' + esc(d.count) + '</span>';
            });
            html += '</div>';
        }
        box.innerHTML = html;
    }

    window.alLoadStats = function () {
        doPoster('/audit-log/stats', currentFilterParams(), function (res) {
            if (res && res.success) {
                renderStats(res.data || {});
            } else {
                renderStats(null);
            }
        });
    };

    /* Wave59-A：按当前筛选条件导出统计摘要 CSV（动态隐藏表单 POST，文件下载） */
    window.alExportStats = function () {
        var f = document.createElement('form');
        f.method = 'post';
        f.style.display = 'none';
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/audit-log/stats/export';
        var p = currentFilterParams();
        Object.keys(p).forEach(function (k) {
            var input = document.createElement('input');
            input.type = 'hidden';
            input.name = k;
            input.value = p[k] == null ? '' : p[k];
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

    /* Wave50-A：按当前筛选条件导出 CSV（隐藏表单 POST，文件下载） */
    window.alExport = function () {
        var f = el('alExportForm');
        if (!f) {
            return;
        }
        f.elements.operator.value = el('alOperator') ? el('alOperator').value.trim() : '';
        f.elements.action.value = el('alAction') ? el('alAction').value.trim() : '';
        f.elements.source.value = el('alSource') ? el('alSource').value : '';
        f.elements.status.value = el('alStatus') ? el('alStatus').value : '';
        f.elements.beginTime.value = normalizeTime(el('alBegin') ? el('alBegin').value : '');
        f.elements.endTime.value = normalizeTime(el('alEnd') ? el('alEnd').value : '');
        f.elements.order.value = el('alOrder') ? el('alOrder').value : '';
        saveAlOrder();
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/audit-log/export';
        f.submit();
    };

    /* Wave52-A：异步导出任务（创建 / 列表 / 下载） */
    var TASK_STATUS_LABEL = { PENDING: '排队中', RUNNING: '生成中', SUCCESS: '已完成', FAILED: '失败' };
    var TASK_STATUS_BADGE = { PENDING: 'badge-warning', RUNNING: 'badge-info', SUCCESS: 'badge-success', FAILED: 'badge-error' };

    function currentFilterParams() {
        return {
            operator: el('alOperator') ? el('alOperator').value.trim() : '',
            action: el('alAction') ? el('alAction').value.trim() : '',
            source: el('alSource') ? el('alSource').value : '',
            status: el('alStatus') ? el('alStatus').value : '',
            order: el('alOrder') ? el('alOrder').value : '',
            beginTime: normalizeTime(el('alBegin') ? el('alBegin').value : ''),
            endTime: normalizeTime(el('alEnd') ? el('alEnd').value : '')
        };
    }

    function filterText(p) {
        if (!p) {
            return '';
        }
        var parts = [];
        if (p.operator) {
            parts.push('操作者=' + p.operator);
        }
        if (p.action) {
            parts.push('动作=' + p.action);
        }
        if (p.source) {
            parts.push('来源=' + sourceLabel(p.source));
        }
        if (p.status) {
            parts.push('状态=' + p.status);
        }
        if (p.beginTime) {
            parts.push('起=' + p.beginTime);
        }
        if (p.endTime) {
            parts.push('止=' + p.endTime);
        }
        return parts.length ? parts.join(' · ') : '全部记录';
    }

    function renderTasks(list) {
        var body = el('alTaskTable');
        if (!body) {
            return;
        }
        if (!list || !list.length) {
            body.innerHTML = '<tr><td colspan="7" class="list-placeholder-cell">暂无导出任务</td></tr>';
            return;
        }
        var html = '';
        list.forEach(function (t) {
            var rowsText = (t.rows != null ? t.rows : '-') + ' / ' + (t.total != null ? t.total : '-');
            var note = t.error ? String(t.error) : (t.note || filterText(t.params));
            // Wave74：任务进度百分比（后端 progress 字段；旧任务缺省按状态推导：SUCCESS→100，RUNNING→50，其余 0）
            var progress = t.progress != null
                ? Number(t.progress)
                : (t.status === 'SUCCESS' ? 100 : (t.status === 'RUNNING' ? 50 : 0));
            // Wave71：重试次数上限（与后端 MAX_ATTEMPTS=3 一致），达上限显示提示不再给出重试按钮
            var retryAllowed = !t.attempts || Number(t.attempts) < 3;
            var action = t.status === 'SUCCESS'
                ? '<button type="button" class="btn btn-info btn-sm" onclick="alDownloadTask(\'' + esc(t.id) + '\')">下载</button>'
                : (t.status === 'FAILED'
                    ? (retryAllowed
                        ? '<button type="button" class="btn btn-warning btn-sm" onclick="alRetryTask(\'' + esc(t.id) + '\')">重试</button>'
                        : '<span class="text-tertiary" style="font-size:11px;">已达重试上限</span>')
                    : '-');
            html += '<tr>'
                + '<td style="font-size:12px;">' + esc(t.id || '-')
                + (t.attempts ? ' <span class="text-tertiary" style="font-size:10px;">×' + esc(t.attempts) + '</span>' : '')
                + '</td>'
                + '<td><span class="badge ' + badgeFor(TASK_STATUS_BADGE, t.status) + '">'
                + esc(TASK_STATUS_LABEL[t.status] || t.status || '-') + '</span>'
                + ' <span class="text-tertiary al-task-progress" style="font-size:11px;">' + progress + '%</span></td>'
                + '<td>' + esc(t.operator || '-') + '</td>'
                + '<td class="text-tertiary" style="font-size:12px;white-space:nowrap;">' + esc(t.createdAt || '-') + '</td>'
                + '<td>' + esc(rowsText) + '</td>'
                + '<td class="text-tertiary">' + esc(note || '-') + '</td>'
                + '<td>' + action + '</td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    /* Wave69-B：导出任务进行中自动轮询（存在 PENDING/RUNNING 时每 1.5 秒刷新直到全部完成） */
    var taskPollTimer = null;

    function scheduleTaskPoll(list) {
        var active = false;
        (list || []).forEach(function (t) {
            if (t && (t.status === 'PENDING' || t.status === 'RUNNING')) {
                active = true;
            }
        });
        if (taskPollTimer) {
            clearTimeout(taskPollTimer);
            taskPollTimer = null;
        }
        if (active) {
            taskPollTimer = setTimeout(function () {
                window.alLoadTasks();
            }, 1500);
        }
    }

    window.alLoadTasks = function () {
        doPoster('/audit-log/export-task-list', {}, function (res) {
            if (res && res.success) {
                var list = res.data || [];
                renderTasks(list);
                scheduleTaskPoll(list);
            }
        });
    };

    window.alCreateTask = function () {
        doPoster('/audit-log/export-task-create', currentFilterParams(), function (res) {
            if (res && res.success) {
                if (typeof bootGrowl === 'function') {
                    bootGrowl('异步导出任务已创建', 'success');
                }
                alLoadTasks();
                setTimeout(alLoadTasks, 800);
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '创建导出任务失败', 'danger');
            }
        });
    };

    window.alDownloadTask = function (id) {
        var f = el('alTaskDownloadForm');
        if (!f) {
            return;
        }
        f.elements.id.value = id;
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/audit-log/export-task-download';
        f.submit();
    };

    /* Wave60-A：失败任务重试（重置为排队中并重新执行） */
    window.alRetryTask = function (id) {
        doPoster('/audit-log/export-task-retry', { id: id }, function (res) {
            if (res && res.success) {
                if (typeof bootGrowl === 'function') {
                    bootGrowl('已重新提交导出任务', 'success');
                }
                alLoadTasks();
                setTimeout(alLoadTasks, 800);
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '重试失败', 'danger');
            }
        });
    };

    /* Wave67：批量重试所有失败任务（一次重置为排队中并重新执行） */
    window.alRetryAllFailed = function () {
        doPoster('/audit-log/export-task-retry-all', {}, function (res) {
            if (res && res.success) {
                var n = (res.data && res.data.retried) || 0;
                if (typeof bootGrowl === 'function') {
                    bootGrowl(n > 0 ? ('已重新提交 ' + n + ' 个失败任务') : '没有失败任务需要重试',
                        n > 0 ? 'success' : 'info');
                }
                alLoadTasks();
                if (n > 0) {
                    setTimeout(alLoadTasks, 800);
                }
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '批量重试失败', 'danger');
            }
        });
    };

    /* Wave62-A：清理已结束（成功/失败）导出任务并删除其导出文件（排队中/生成中保留） */
    window.alClearTasks = function () {
        if (typeof window.confirm === 'function'
            && !window.confirm('将清理所有已完成/失败的任务并删除其导出文件，确定继续？')) {
            return;
        }
        doPoster('/audit-log/export-task-clear', { which: 'all' }, function (res) {
            if (res && res.success) {
                if (typeof bootGrowl === 'function') {
                    bootGrowl('已清理 ' + ((res.data && res.data.removed) || 0) + ' 个已结束任务', 'success');
                }
                alLoadTasks();
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '清理失败', 'danger');
            }
        });
    };

    var operatorInput = el('alOperator');
    if (operatorInput) {
        operatorInput.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                window.alQuery();
            }
        });
    }

    /* Wave73：排序偏好记忆（localStorage dbsync_al_order，刷新/重进页面保持上次排序） */
    function applySavedAlOrder() {
        try {
            var saved = window.localStorage ? window.localStorage.getItem('dbsync_al_order') : null;
            if (saved === 'asc' || saved === 'desc') {
                var sel = el('alOrder');
                if (sel) {
                    sel.value = saved;
                }
            }
        } catch (e) {
            // 忽略隐私模式等异常
        }
    }

    function saveAlOrder() {
        try {
            var sel = el('alOrder');
            if (sel && window.localStorage) {
                window.localStorage.setItem('dbsync_al_order', sel.value);
            }
        } catch (e) {
            // 忽略
        }
    }

    var alOrderSel = el('alOrder');
    if (alOrderSel) {
        alOrderSel.addEventListener('change', saveAlOrder);
    }

    $(function () {
        applySavedAlOrder();
        window.alQuery();
        window.alLoadTasks();
    });
})();
