/*
 * DBDataSync · ETL 通知中心（Wave41-A）
 * 展示 Wave40-C 通知节点落盘的发送记录：接收人过滤、查询与清空。
 * 依赖全局 doPoster（framework.js）与 jQuery。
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

    function toast(message, type) {
        if (typeof window.bootGrowl === 'function') {
            window.bootGrowl(message, type || 'success');
        }
    }

    function renderList(notices) {
        var box = el('enList');
        if (!box) {
            return;
        }
        if (!notices || !notices.length) {
            box.innerHTML = '<div class="list-placeholder">暂无通知</div>';
            return;
        }
        var html = '';
        notices.forEach(function (n) {
            html += '<div style="border:1px solid var(--border-color, #e3e6ea);border-radius:10px;padding:12px 14px;margin-bottom:10px;">'
                + '<div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:6px;">'
                + '<span style="font-weight:600;">' + escapeHtml(n.title || '未命名通知') + '</span>'
                + '<span class="badge badge-info">' + escapeHtml(n.receiver || 'admin') + '</span>'
                + '<span class="text-tertiary" style="font-size:11.5px;white-space:nowrap;margin-left:auto;">' + escapeHtml(n.time || '-') + '</span>'
                + '</div>'
                + '<pre style="margin:0;white-space:pre-wrap;word-break:break-all;font-size:12.5px;font-family:inherit;border:none;padding:0;background:transparent;">' + escapeHtml(n.content || '') + '</pre>'
                + '</div>';
        });
        box.innerHTML = html;
    }

    window.enRefresh = function () {
        var receiver = '';
        var input = el('enReceiver');
        if (input) {
            receiver = input.value;
        }
        doPoster('/etl-notice/list', { receiver: receiver, limit: 50 }, function (res) {
            if (res && res.success) {
                renderList(res.data || []);
            }
        });
    };

    window.enClear = function () {
        if (!window.confirm('确定清空全部管道通知？清空后不可恢复。')) {
            return;
        }
        doPoster('/etl-notice/clear', {}, function (res) {
            if (res && res.success) {
                toast('通知已清空');
                window.enRefresh();
            }
        });
    };

    $(function () {
        window.enRefresh();
    });
})();
