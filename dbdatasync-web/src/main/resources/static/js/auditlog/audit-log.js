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
            source: el('alSource') ? el('alSource').value : '',
            beginTime: normalizeTime(el('alBegin') ? el('alBegin').value : ''),
            endTime: normalizeTime(el('alEnd') ? el('alEnd').value : '')
        };
        doPoster('/audit-log/query', params, function (res) {
            if (res && res.success) {
                render(res.data || []);
            } else {
                render([]);
            }
        });
    };

    /* Wave50-A：按当前筛选条件导出 CSV（隐藏表单 POST，文件下载） */
    window.alExport = function () {
        var f = el('alExportForm');
        if (!f) {
            return;
        }
        f.elements.operator.value = el('alOperator') ? el('alOperator').value.trim() : '';
        f.elements.source.value = el('alSource') ? el('alSource').value : '';
        f.elements.beginTime.value = normalizeTime(el('alBegin') ? el('alBegin').value : '');
        f.elements.endTime.value = normalizeTime(el('alEnd') ? el('alEnd').value : '');
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/audit-log/export';
        f.submit();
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

    $(function () {
        window.alQuery();
    });
})();
