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
            return null;
        }
        var row = document.createElement('div');
        row.style.cssText = role === 'user'
            ? 'align-self:flex-end; max-width:72%; padding:8px 12px; border-radius:10px 10px 0 10px; background:#2563eb; color:#fff; font-size:13px; line-height:1.6; word-break:break-all;'
            : 'align-self:flex-start; max-width:78%; padding:8px 12px; border-radius:10px 10px 10px 0; background:#f3f4f6; color:#1f2937; font-size:13px; line-height:1.6; word-break:break-all;';
        row.innerHTML = html;
        box.appendChild(row);
        box.scrollTop = box.scrollHeight;
        return row;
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

    /* 非流式提问（Wave44/48 原逻辑） */
    function askByPoster(question) {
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
                if (data.model) {
                    html += ' <span style="display:inline-block; margin-left:4px; padding:1px 6px; border-radius:8px; background:#ecfdf5; color:#047857; font-size:10px; vertical-align:1px;">模型：' + esc(data.model) + '</span>';
                }
                bubble('bot', html);
                session.push({ role: 'user', content: question });
                session.push({ role: 'assistant', content: data.answer || '' });
            } else {
                bubble('bot', esc((res && res.message) || '查询失败，请稍后重试'));
            }
        });
    }

    /* Wave56-A：流式提问（SSE：/chat-dba/ask-stream，逐段渲染 delta；final 事件走规则答案；失败回退非流式） */
    function askByStream(question) {
        var botRow = bubble('bot', '<span style="opacity:.7;">思考中…</span>');
        var answer = '';
        var extra = '';
        var doneModel = '';
        var finished = false;
        var reader = null;
        var buffer = '';
        var decoder = new TextDecoder('utf-8');

        function paint() {
            if (!botRow) {
                return;
            }
            var modelTag = doneModel
                ? ' <span style="display:inline-block; margin-left:4px; padding:1px 6px; border-radius:8px; background:#ecfdf5; color:#047857; font-size:10px; vertical-align:1px;">模型：' + esc(doneModel) + '</span>'
                : '';
            botRow.innerHTML = (esc(answer || '思考中…')) + extra + modelTag;
            var box = el('cdMessages');
            if (box) {
                box.scrollTop = box.scrollHeight;
            }
        }

        function handleEvent(raw) {
            if (!raw || raw === '[DONE]') {
                finished = true;
                return;
            }
            var evt;
            try {
                evt = JSON.parse(raw);
            } catch (e) {
                return;
            }
            if (evt.type === 'delta') {
                answer += evt.content || '';
                paint();
            } else if (evt.type === 'done') {
                if (!answer && evt.full) {
                    answer = evt.full;
                }
                doneModel = evt.model || '';
                paint();
            } else if (evt.type === 'final') {
                var data = evt.data || {};
                answer = data.answer || '暂无回答';
                var tip = summarize(data.data);
                extra = tip ? '<br/><span style="font-size:11px; opacity:.7;">' + esc(tip) + '</span>' : '';
                if (data.resolved) {
                    extra += ' <span style="display:inline-block; margin-left:4px; padding:1px 6px; border-radius:8px; background:#e0e7ff; color:#4338ca; font-size:10px; vertical-align:1px;">已关联上文</span>';
                }
                paint();
                session.push({ role: 'user', content: question });
                session.push({ role: 'assistant', content: answer });
            } else if (evt.type === 'error') {
                answer = evt.message || '流式问答失败';
                paint();
            }
        }

        function pump() {
            if (finished || !reader) {
                if (!finished && !answer) {
                    answer = '暂无回答';
                    paint();
                }
                return;
            }
            reader.read().then(function (result) {
                if (result.done) {
                    if (!finished && !answer) {
                        answer = '暂无回答';
                        paint();
                    }
                    return;
                }
                buffer += decoder.decode(result.value, { stream: true });
                var idx;
                while ((idx = buffer.indexOf('\n')) >= 0) {
                    var line = buffer.slice(0, idx).replace(/\r$/, '');
                    buffer = buffer.slice(idx + 1);
                    if (line.indexOf('data:') === 0) {
                        handleEvent(line.slice(5).trim());
                    }
                }
                pump();
            }).catch(function (e) {
                if (!answer) {
                    answer = '流式问答失败：' + (e && e.message ? e.message : '网络异常');
                    paint();
                }
            });
        }

        var body = new URLSearchParams();
        body.append('question', question);
        body.append('history', JSON.stringify(session.slice(-12)));
        var streamUrl = (typeof $basePath !== 'undefined' ? $basePath : '') + '/chat-dba/ask-stream';
        fetch(streamUrl, {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: body
        }).then(function (resp) {
            if (!resp.ok || !resp.body || !resp.body.getReader) {
                throw new Error('流式接口不可用');
            }
            reader = resp.body.getReader();
            pump();
        }).catch(function () {
            if (botRow && botRow.parentNode) {
                botRow.parentNode.removeChild(botRow);
            }
            askByPoster(question);
        });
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
        var streamBox = el('cdStream');
        if (streamBox && streamBox.checked && typeof fetch === 'function' && typeof TextDecoder !== 'undefined') {
            askByStream(question);
            return;
        }
        askByPoster(question);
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
