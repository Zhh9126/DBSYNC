/*
 * DBDataSync · AI 配置（Wave47-B）
 * 动态 LLM 网关配置：lcLoad / lcSave / lcTest，复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function fill(data) {
        el('lcEnabled').checked = data.enabled === true;
        el('lcApiUrl').value = data.apiUrl || '';
        el('lcModel').value = data.model || '';
        el('lcChatModel').value = data.chatModel || '';
        el('lcText2SqlModel').value = data.text2SqlModel || '';
        el('lcTimeout').value = data.timeoutMillis || 15000;
        var key = el('lcApiKey');
        key.value = '';
        key.placeholder = data.apiKey ? String(data.apiKey) : '未设置';
        renderEngine(data);
        var updatedAt = data.updatedAt || '';
        el('lcUpdatedAt').innerHTML = updatedAt
            ? '配置更新于 ' + esc(updatedAt)
            : '尚未保存过动态配置（未启用时智能诊断/语句生成使用本地规则引擎）';
    }

    function renderEngine(data) {
        var llm = data.enabled === true && !!(data.apiUrl && data.apiKey && data.model);
        var badge = el('lcEngineBadge');
        badge.className = 'badge ' + (llm ? 'badge-success' : 'badge-warning');
        badge.textContent = llm ? 'LLM 网关' : '本地规则引擎';
        // Wave67：展示主模型与各场景生效模型（场景模型留空回退主模型）
        var mainModel = data.model || '-';
        var chatModel = data.chatModel || mainModel;
        var text2SqlModel = data.text2SqlModel || mainModel;
        var summary = el('lcModelSummary');
        if (summary) {
            summary.textContent = '主 ' + mainModel + ' · 智能诊断 ' + chatModel + ' · 语句生成 ' + text2SqlModel;
        }
    }

    /* Wave69：LLM 用量统计展示（累计调用 / 成功失败 / 平均与最大延迟） */
    function renderUsage(u) {
        var box = el('lcUsage');
        if (!box) {
            return;
        }
        if (!u) {
            box.textContent = '暂无用量数据';
            return;
        }
        var text = '调用 ' + (u.totalCalls != null ? u.totalCalls : 0) + ' 次（问答 ' + (u.chatCalls || 0)
            + ' / 流式 ' + (u.streamCalls || 0) + '）· 成功 ' + (u.successCalls || 0)
            + ' · 失败 ' + (u.failedCalls || 0) + ' · 平均 ' + (u.avgLatencyMillis || 0)
            + ' ms · 最大 ' + (u.maxLatencyMillis || 0) + ' ms';
        if (u.lastCallAt) {
            text += ' · 最近 ' + u.lastCallAt;
        }
        if (u.lastError) {
            text += ' · 最近错误：' + String(u.lastError).substring(0, 80);
        }
        // Wave73：按场景用量分布（chat / stream / probe / text2sql 等，按调用次数降序）
        var byScene = u.byScene || [];
        if (byScene.length) {
            var sceneParts = [];
            byScene.forEach(function (s) {
                sceneParts.push(s.scene + ' ' + s.calls + ' 次（成功 ' + s.success + ' / 失败 ' + s.failed + '）');
            });
            text += ' · 按场景：' + sceneParts.join('、');
        }
        // Wave70：按模型维度用量分布（按调用次数降序）
        var byModel = u.byModel || [];
        if (byModel.length) {
            var parts = [];
            byModel.forEach(function (m) {
                parts.push(m.model + ' ' + m.calls + ' 次（成功 ' + m.success + ' / 失败 ' + m.failed + '）');
            });
            text += ' · 按模型：' + parts.join('、');
        }
        // Wave71：按日用量分布（最近 7 个有数据日期，最新在后）
        var byDay = u.byDay || [];
        if (byDay.length) {
            var dayParts = [];
            byDay.forEach(function (d) {
                dayParts.push(d.date + ' ' + d.calls + ' 次');
            });
            text += ' · 近 7 天：' + dayParts.join('、');
        }
        box.textContent = text;
    }

    window.lcLoadUsage = function () {
        doPoster('/llm-config/usage', {}, function (res) {
            if (res && res.success) {
                renderUsage(res.data || {});
            } else {
                renderUsage(null);
            }
        });
    };

    /* Wave70：重置 LLM 用量统计（清零调用次数 / 延迟 / 按模型分布，非只读角色） */
    window.lcResetUsage = function () {
        if (typeof window.confirm === 'function'
            && !window.confirm('确定重置 LLM 用量统计（清零调用次数 / 延迟 / 按模型分布）？')) {
            return;
        }
        doPoster('/llm-config/usage/reset', {}, function (res) {
            if (res && res.success) {
                renderUsage(res.data || {});
                if (typeof bootGrowl === 'function') {
                    bootGrowl('LLM 用量统计已重置', 'success');
                }
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '重置失败', 'danger');
            }
        });
    };

    /* Wave72：导出 LLM 用量 CSV（汇总 / 按模型 / 按日，动态表单 POST 文件下载） */
    window.lcExportUsage = function () {
        var f = document.createElement('form');
        f.method = 'post';
        f.style.display = 'none';
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/llm-config/usage/export';
        document.body.appendChild(f);
        f.submit();
        setTimeout(function () {
            if (f.parentNode) {
                f.parentNode.removeChild(f);
            }
        }, 500);
    };

    window.lcLoad = function () {
        doPoster('/llm-config/get', {}, function (res) {
            if (res && res.success) {
                fill(res.data || {});
            }
            window.lcLoadUsage();
        });
    };

    window.lcSave = function () {
        var apiKey = el('lcApiKey').value;
        var hadKey = (el('lcApiKey').placeholder || '').indexOf('****') >= 0;
        if (!apiKey && hadKey && !window.confirm('密钥留空保存将清除已配置的密钥，确定继续？')) {
            return;
        }
        var params = {
            enabled: el('lcEnabled').checked ? 'true' : 'false',
            apiUrl: el('lcApiUrl').value.trim(),
            apiKey: apiKey.trim(),
            model: el('lcModel').value.trim(),
            chatModel: el('lcChatModel').value.trim(),
            text2SqlModel: el('lcText2SqlModel').value.trim(),
            timeoutMillis: el('lcTimeout').value
        };
        doPoster('/llm-config/save', params, function (res) {
            if (res && res.success) {
                fill(res.data || {});
                if (typeof bootGrowl === 'function') {
                    bootGrowl('LLM 配置已保存', 'success');
                }
            } else {
                if (typeof bootGrowl === 'function') {
                    bootGrowl((res && res.message) || '保存失败', 'danger');
                }
            }
        });
    };

    window.lcTest = function () {
        var badge = el('lcTestBadge');
        badge.style.display = 'inline-block';
        badge.className = 'badge badge-outline';
        badge.textContent = '测试中…';
        badge.title = '';
        doPoster('/llm-config/test', {}, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                if (data.ok) {
                    badge.className = 'badge badge-success';
                    badge.textContent = '连接成功 ' + (data.latencyMillis != null ? data.latencyMillis + ' ms' : '');
                    badge.title = '';
                } else {
                    badge.className = 'badge badge-error';
                    badge.textContent = '连接失败';
                    badge.title = String(data.error || '未知错误');
                    if (typeof bootGrowl === 'function') {
                        bootGrowl('连接失败：' + String(data.error || '未知错误').substring(0, 120), 'danger');
                    }
                }
            } else {
                badge.className = 'badge badge-error';
                badge.textContent = '测试失败';
                badge.title = (res && res.message) || '';
                if (typeof bootGrowl === 'function') {
                    bootGrowl((res && res.message) || '测试请求失败', 'danger');
                }
            }
        });
    };

    /* Wave65：流式能力探针（验证网关是否支持 stream=true SSE 流式返回） */
    window.lcTestStream = function () {
        var badge = el('lcStreamBadge');
        badge.style.display = 'inline-block';
        badge.className = 'badge badge-outline';
        badge.textContent = '流式测试中…';
        badge.title = '';
        doPoster('/llm-config/test-stream', {}, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                if (data.ok) {
                    badge.className = 'badge badge-success';
                    badge.textContent = '流式可用 ' + (data.deltas != null ? data.deltas : 0) + ' 段'
                        + (data.latencyMillis != null ? ' · ' + data.latencyMillis + ' ms' : '');
                    badge.title = '模型：' + String(data.model || '') + '；样例：' + String(data.sample || '');
                } else {
                    badge.className = 'badge badge-error';
                    badge.textContent = '流式不可用';
                    badge.title = String(data.error || '未知错误');
                    if (typeof bootGrowl === 'function') {
                        bootGrowl('流式不可用：' + String(data.error || '未知错误').substring(0, 120), 'danger');
                    }
                }
            } else {
                badge.className = 'badge badge-error';
                badge.textContent = '流式测试失败';
                badge.title = (res && res.message) || '';
                if (typeof bootGrowl === 'function') {
                    bootGrowl((res && res.message) || '流式测试请求失败', 'danger');
                }
            }
        });
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', window.lcLoad);
    } else {
        window.lcLoad();
    }
})();
