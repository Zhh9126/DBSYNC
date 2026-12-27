/*
 * DBDataSync · 智能诊断问答（Wave44-A；Wave48-C 多轮会话）
 * 自然语言提问 → /chat-dba/ask（携带最近 6 轮历史）→ 机器人气泡（answer + data 摘要），
 * 模块内保留会话数组 session 供后端指代消解；resolved=true 气泡加“已关联上文”徽标；
 * 复用主框架 doPoster；window.cdClear 清空会话与消息区并重置欢迎语。
 */
(function () {
    'use strict';

    var session = [];
    var WELCOME = '您好，可问我：平台同步任务状态 / SQL 优化建议（粘贴 SELECT） / 数据资产情况';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function bubble(role, html) {
        var box = el('cdMessages');
        if (!box) {
            return;
        }
        var row = document.createElement('div');
        row.style.cssText = role === 'user'
            ? 'align-self:flex-end; max-width:72%; padding:8px 12px; border-radius:10px 10px 0 10px; background:#2563eb; color:#fff; font-size:13px; line-height:1.6; word-break:break-all;'
            : 'align-self:flex-start; max-width:78%; padding:8px 12px; border-radius:10px 10px 10px 0; background:#f3f4f6; color:#1f2937; font-size:13px; line-height:1.6; word-break:break-all;';
        row.innerHTML = html;
        box.appendChild(row);
        box.scrollTop = box.scrollHeight;
    }

    function summarize(data) {
        if (!data) {
            return '';
        }
        if (data.summary && data.summary.total !== undefined) {
            var s = data.summary;
            return '建议总数 ' + s.total + '（严重 ' + (s.critical || 0) + ' / 警告 ' + (s.warn || 0) + ' / 提示 ' + (s.info || 0) + '）';
        }
        if (data.mappingCount !== undefined) {
            return '同步任务 ' + data.mappingCount + ' · 运行中 ' + data.runningCount
                + ' · 对比 ' + data.compareCount + ' · ETL ' + data.etlCount
                + (data.lastSyncAt ? ' · 最近同步 ' + data.lastSyncAt : '');
        }
        return '';
    }

    window.cdAsk = function () {
        var input = el('cdInput');
        if (!input) {
            return;
        }
        var question = input.value.replace(/^\s+|\s+$/g, '');
        if (!question) {
            return;
        }
        input.value = '';
        bubble('user', esc(question));
        doPoster('/chat-dba/ask', { question: question, history: JSON.stringify(session.slice(-12)) }, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                var html = esc(data.answer || '暂无回答');
                var tip = summarize(data.data);
                if (tip) {
                    html += '<br/><span style="font-size:11px; opacity:.7;">' + esc(tip) + '</span>';
                }
                if (data.resolved) {
                    html += ' <span style="display:inline-block; margin-left:4px; padding:1px 6px; border-radius:8px; background:#e0e7ff; color:#4338ca; font-size:10px; vertical-align:1px;">已关联上文</span>';
                }
                bubble('bot', html);
                session.push({ role: 'user', content: question });
                session.push({ role: 'assistant', content: data.answer || '' });
            } else {
                bubble('bot', esc((res && res.message) || '查询失败，请稍后重试'));
            }
        });
    };

    window.cdClear = function () {
        session = [];
        var box = el('cdMessages');
        if (box) {
            box.innerHTML = '';
        }
        bubble('bot', WELCOME);
    };

    $(function () {
        bubble('bot', WELCOME);
    });
})();
