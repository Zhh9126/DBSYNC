/*
 * DBDataSync · 数据归档（Wave48-B；Wave49-A 定时归档；Wave50-B 执行历史）
 * 运行数据按天数归档与清理：run / clean / list / schedule/get / schedule/save / history，
 * 复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function escapeHtml(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function formatSize(size) {
        var n = Number(size);
        if (!isFinite(n) || n < 0) {
            return '-';
        }
        if (n < 1024) {
            return n + ' B';
        }
        if (n < 1024 * 1024) {
            return (n / 1024).toFixed(1) + ' KB';
        }
        if (n < 1024 * 1024 * 1024) {
            return (n / 1024 / 1024).toFixed(2) + ' MB';
        }
        return (n / 1024 / 1024 / 1024).toFixed(2) + ' GB';
    }

    function growl(msg, type) {
        if (typeof bootGrowl === 'function') {
            bootGrowl(msg, type);
        }
    }

    function renderResult(data) {
        var box = el('daResult');
        if (!box) {
            return;
        }
        if (!data) {
            box.innerHTML = '<div class="list-placeholder">无执行结果</div>';
            return;
        }
        var html = '<div class="mb-2" style="padding:0 12px;">归档天数 '
            + escapeHtml(data.days != null ? data.days : '-')
            + ' · 执行时间 ' + escapeHtml(data.archivedAt || '-')
            + '</div>'
            + '<table class="table"><thead><tr>'
            + '<th>目标</th><th style="width:80px;">归档数</th><th style="width:80px;">保留数</th><th>说明</th>'
            + '</tr></thead><tbody>';
        var targets = data.targets || [];
        if (!targets.length) {
            html += '<tr><td colspan="4" class="list-placeholder-cell">无归档目标</td></tr>';
        }
        targets.forEach(function (t) {
            html += '<tr>'
                + '<td><div class="font-medium">' + escapeHtml(t.key || '-') + '</div>'
                + '<div class="text-tertiary" style="font-size:11.5px;">' + escapeHtml(t.path || '-') + '</div></td>'
                + '<td><span class="badge badge-info">' + escapeHtml(t.archived != null ? t.archived : '-') + '</span></td>'
                + '<td><span class="badge badge-outline">' + escapeHtml(t.kept != null ? t.kept : '-') + '</span></td>'
                + '<td class="text-tertiary">' + escapeHtml(t.note || '-') + '</td>'
                + '</tr>';
        });
        html += '</tbody></table>';
        box.innerHTML = html;
    }

    function renderCleanResult(data) {
        var box = el('daResult');
        if (!box) {
            return;
        }
        var html = '<div class="mb-2" style="padding:0 12px;">保留天数 '
            + escapeHtml(data && data.keepDays != null ? data.keepDays : '-')
            + ' · 清理时间 ' + escapeHtml((data && data.cleanedAt) || '-')
            + '</div>'
            + '<table class="table"><thead><tr>'
            + '<th>删除归档文件数</th>'
            + '</tr></thead><tbody>'
            + '<tr><td><span class="badge badge-error">' + escapeHtml(data && data.deleted != null ? data.deleted : 0) + '</span></td></tr>'
            + '</tbody></table>';
        box.innerHTML = html;
    }

    function renderList(list) {
        var box = el('daList');
        if (!box) {
            return;
        }
        if (!list || !list.length) {
            box.innerHTML = '<div class="list-placeholder">暂无归档文件</div>';
            return;
        }
        var html = '<table class="table"><thead><tr>'
            + '<th>文件名</th><th style="width:90px;">大小</th><th style="width:80px;">条数</th><th style="width:150px;">归档时间</th>'
            + '</tr></thead><tbody>';
        list.forEach(function (a) {
            html += '<tr>'
                + '<td><div class="font-medium">' + escapeHtml(a.file || '-') + '</div>'
                + '<div class="text-tertiary" style="font-size:11.5px;">' + escapeHtml(a.key || '-') + '</div></td>'
                + '<td><span class="badge badge-outline">' + escapeHtml(formatSize(a.size)) + '</span></td>'
                + '<td class="text-tertiary">' + escapeHtml(a.count != null ? a.count : '-') + '</td>'
                + '<td class="text-tertiary">' + escapeHtml(a.lastModified || '-') + '</td>'
                + '</tr>';
        });
        html += '</tbody></table>';
        box.innerHTML = html;
    }

    window.daRun = function () {
        var days = el('daDays') ? el('daDays').value : '';
        doPoster('/data-archive/run', { days: days }, function (res) {
            if (res && res.success) {
                renderResult(res.data || {});
                growl('归档执行完成', 'success');
                daLoadList();
                daLoadHistory();
            }
        });
    };

    window.daClean = function () {
        if (!window.confirm('确认清理归档文件？删除后不可恢复。')) {
            return;
        }
        if (!window.confirm('将删除保留天数之外的归档文件，再次确认执行？')) {
            return;
        }
        var days = el('daKeep') ? el('daKeep').value : '';
        doPoster('/data-archive/clean', { days: days }, function (res) {
            if (res && res.success) {
                renderCleanResult(res.data || {});
                growl('归档清理完成，删除 ' + ((res.data && res.data.deleted) || 0) + ' 个文件', 'success');
                daLoadList();
            }
        });
    };

    window.daLoadList = function () {
        doPoster('/data-archive/list', {}, function (res) {
            if (res && res.success) {
                renderList(res.data || []);
            }
        });
    };

    /* Wave49-A 定时归档：配置查询/保存 */
    function scheduleInfoText(data) {
        if (!data) {
            return '尚未加载定时配置';
        }
        var text = (data.enabled ? '已启用' : '未启用')
            + ' · cron ' + (data.cron || '-')
            + ' · 归档天数 ' + (data.days != null ? data.days : '-');
        if (data.lastRunAt) {
            text += ' · 最近自动执行 ' + data.lastRunAt
                + '（归档 ' + (data.lastArchived != null ? data.lastArchived : 0) + ' 条）';
        }
        if (data.lastSummary) {
            text += ' · ' + data.lastSummary;
        }
        return text;
    }

    window.daLoadSchedule = function () {
        doPoster('/data-archive/schedule/get', {}, function (res) {
            if (!res || !res.success) {
                return;
            }
            var d = res.data || {};
            if (el('daSchedEnabled')) {
                el('daSchedEnabled').checked = !!d.enabled;
            }
            if (el('daSchedCron')) {
                el('daSchedCron').value = d.cron || '';
            }
            if (el('daSchedDays')) {
                el('daSchedDays').value = d.days != null ? d.days : 30;
            }
            if (el('daSchedInfo')) {
                el('daSchedInfo').textContent = scheduleInfoText(d);
            }
        });
    };

    window.daSaveSchedule = function () {
        var enabled = el('daSchedEnabled') && el('daSchedEnabled').checked;
        var cron = el('daSchedCron') ? el('daSchedCron').value : '';
        var days = el('daSchedDays') ? el('daSchedDays').value : '';
        doPoster('/data-archive/schedule/save', {
            enabled: enabled ? 'true' : 'false',
            cron: cron,
            days: days
        }, function (res) {
            if (res && res.success) {
                var d = res.data || {};
                if (el('daSchedInfo')) {
                    el('daSchedInfo').textContent = scheduleInfoText(d);
                }
                growl('定时归档配置已保存', 'success');
            }
        });
    };

    /* Wave50-B 执行历史：手动与定时归档执行记录 */
    function triggerLabel(v) {
        if (v === 'SCHEDULED') {
            return '定时';
        }
        if (v === 'MANUAL') {
            return '手动';
        }
        return v || '-';
    }

    function renderHistory(list) {
        var box = el('daHistory');
        if (!box) {
            return;
        }
        if (!list || !list.length) {
            box.innerHTML = '<div class="list-placeholder">暂无执行历史</div>';
            return;
        }
        var html = '<table class="table"><thead><tr>'
            + '<th style="width:150px;">时间</th><th style="width:70px;">触发</th><th style="width:100px;">操作者</th>'
            + '<th style="width:80px;">归档天数</th><th style="width:80px;">归档条数</th><th style="width:80px;">保留条数</th><th>目标摘要</th>'
            + '</tr></thead><tbody>';
        list.forEach(function (h) {
            var parts = [];
            (h.targets || []).forEach(function (t) {
                parts.push((t.key || '-') + '=' + (t.archived != null ? t.archived : 0));
            });
            html += '<tr>'
                + '<td class="text-tertiary" style="white-space:nowrap;font-size:12px;">' + escapeHtml(h.at || '-') + '</td>'
                + '<td><span class="badge ' + (h.trigger === 'SCHEDULED' ? 'badge-info' : 'badge-outline') + '">'
                + escapeHtml(triggerLabel(h.trigger)) + '</span></td>'
                + '<td>' + escapeHtml(h.operator || '-') + '</td>'
                + '<td>' + escapeHtml(h.days != null ? h.days : '-') + '</td>'
                + '<td><span class="badge badge-info">' + escapeHtml(h.archived != null ? h.archived : 0) + '</span></td>'
                + '<td>' + escapeHtml(h.kept != null ? h.kept : 0) + '</td>'
                + '<td class="text-tertiary">' + escapeHtml(parts.length ? parts.join(' / ') : '-') + '</td>'
                + '</tr>';
        });
        html += '</tbody></table>';
        box.innerHTML = html;
    }

    window.daLoadHistory = function () {
        doPoster('/data-archive/history', {}, function (res) {
            if (res && res.success) {
                renderHistory(res.data || []);
            }
        });
    };

    $(function () {
        daLoadList();
        daLoadSchedule();
        daLoadHistory();
    });
})();
