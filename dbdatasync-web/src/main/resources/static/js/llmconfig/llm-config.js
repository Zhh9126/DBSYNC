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

    window.lcLoad = function () {
        doPoster('/llm-config/get', {}, function (res) {
            if (res && res.success) {
                fill(res.data || {});
            }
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
