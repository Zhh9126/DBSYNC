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

    /* Wave75：LLM 用量按日趋势 SVG 折线图（最近 N 天连续日期，无数据日补 0；空数据不画图） */
    function renderTrend(t) {
        var box = el('lcUsageTrend');
        if (!box) {
            return;
        }
        if (!t || !t.points || !t.points.length) {
            box.innerHTML = '<span class="text-tertiary" style="font-size:11.5px;">暂无趋势数据</span>';
            return;
        }
        var pts = t.points;
        var max = Number(t.maxCalls || 0);
        if (max <= 0) {
            box.innerHTML = '<span class="text-tertiary" style="font-size:11.5px;">近 ' + esc(t.days || pts.length) + ' 天暂无 LLM 调用</span>';
            return;
        }
        var W = 600, H = 130, left = 30, right = 14, top = 12, bottom = 26;
        var plotW = W - left - right, plotH = H - top - bottom;
        var n = pts.length;
        function xAt(i) {
            return n <= 1 ? left + plotW / 2 : left + plotW * i / (n - 1);
        }
        function yAt(v) {
            return top + plotH - plotH * Number(v || 0) / max;
        }
        var line = [], dots = '', labels = '';
        pts.forEach(function (p, i) {
            var x = xAt(i), y = yAt(p.calls);
            line.push(x.toFixed(1) + ',' + y.toFixed(1));
            dots += '<circle cx="' + x.toFixed(1) + '" cy="' + y.toFixed(1) + '" r="3" fill="#2f6fed">'
                + '<title>' + esc(p.date + '：调用 ' + p.calls + ' 次（成功 ' + p.success + ' / 失败 ' + p.failed + '）') + '</title></circle>';
            if (i === 0 || i === n - 1) {
                labels += '<text x="' + x.toFixed(1) + '" y="' + (H - 7) + '" text-anchor="' + (i === 0 ? 'start' : 'end') + '" font-size="10" fill="currentColor" opacity="0.75">'
                    + esc(String(p.date || '').substring(5)) + '</text>';
            }
        });
        box.innerHTML = '<svg viewBox="0 0 ' + W + ' ' + H + '" style="width:100%;max-width:600px;height:auto;display:block;color:var(--text-tertiary,#94a3b8);" role="img" aria-label="LLM 近 ' + esc(t.days || n) + ' 天调用趋势">'
            + '<line x1="' + left + '" y1="' + (top + plotH) + '" x2="' + (W - right) + '" y2="' + (top + plotH) + '" stroke="currentColor" stroke-opacity="0.3" stroke-width="1"/>'
            + '<text x="4" y="' + (top + 4) + '" font-size="10" fill="currentColor" opacity="0.75">' + esc(String(max)) + '</text>'
            + '<text x="4" y="' + (top + plotH + 4) + '" font-size="10" fill="currentColor" opacity="0.75">0</text>'
            + '<polyline fill="none" stroke="#2f6fed" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" points="' + line.join(' ') + '"/>'
            + dots + labels
            + '</svg>';
    }

    /* Wave76：趋势区间切换（近 7 / 14 / 30 天，localStorage dbsync_lc_trend_days 记忆，非法回退 7） */
    var TREND_KEY = 'dbsync_lc_trend_days';
    var TREND_CHOICES = [7, 14, 30];

    function trendDays() {
        var v = 7;
        try {
            var raw = window.localStorage ? window.localStorage.getItem(TREND_KEY) : null;
            var n = parseInt(raw, 10);
            if (!isNaN(n) && TREND_CHOICES.indexOf(n) >= 0) {
                v = n;
            }
        } catch (e) {
            // 忽略隐私模式等异常
        }
        return v;
    }

    function markTrendButtons(days) {
        TREND_CHOICES.forEach(function (n) {
            var b = el('lcTrendD' + n);
            if (!b) {
                return;
            }
            b.className = 'btn btn-sm ' + (n === days ? 'btn-primary' : 'btn-default');
        });
    }

    window.lcSetTrendDays = function (days) {
        var n = parseInt(days, 10);
        if (isNaN(n) || TREND_CHOICES.indexOf(n) < 0) {
            return;
        }
        try {
            if (window.localStorage) {
                window.localStorage.setItem(TREND_KEY, String(n));
            }
        } catch (e) {
            // 忽略
        }
        window.lcLoadTrend();
    };

    /* Wave75：拉取用量趋势并渲染折线图（Wave76：区间可切换并高亮当前按钮） */
    window.lcLoadTrend = function () {
        var days = trendDays();
        markTrendButtons(days);
        doPoster('/llm-config/usage/trend', {days: String(days)}, function (res) {
            renderTrend(res && res.success ? (res.data || null) : null);
        });
    };

    window.lcLoadUsage = function () {
        doPoster('/llm-config/usage', {}, function (res) {
            if (res && res.success) {
                renderUsage(res.data || {});
            } else {
                renderUsage(null);
            }
        });
        window.lcLoadTrend();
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
                window.lcLoadTrend();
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

    /* Wave77：导出当前区间的用量趋势 CSV（动态表单 POST 文件下载，days 取当前趋势区间） */
    window.lcExportTrend = function () {
        var days = trendDays();
        var f = document.createElement('form');
        f.method = 'post';
        f.style.display = 'none';
        f.action = (typeof $basePath !== 'undefined' ? $basePath : '') + '/llm-config/usage/trend/export';
        var input = document.createElement('input');
        input.type = 'hidden';
        input.name = 'days';
        input.value = String(days);
        f.appendChild(input);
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

    /* Wave163：LLM 网关轻量可达性探测（HTTP 层 ping——不消耗 token 的诊断分层） */
    window.lcPing = function () {
        var badge = el('lcPingBadge');
        badge.style.display = 'inline-block';
        badge.className = 'badge badge-outline';
        badge.textContent = '探测中…';
        badge.title = '';
        doPoster('/llm-config/ping', {}, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                if (data.reachable) {
                    badge.className = 'badge badge-success';
                    badge.textContent = '服务在线' + (data.httpStatus ? '（HTTP ' + String(data.httpStatus).substring(0, 8) + '）' : '')
                        + (data.latencyMillis != null ? ' ' + data.latencyMillis + ' ms' : '');
                    badge.title = String(data.advice || '');
                } else {
                    badge.className = 'badge badge-error';
                    badge.textContent = '不可达';
                    badge.title = String(data.httpStatus || '') + ' ' + String(data.advice || '');
                    if (typeof bootGrowl === 'function') {
                        bootGrowl('LLM 网关不可达——' + String(data.advice || '').substring(0, 120), 'warning');
                    }
                }
            } else {
                badge.className = 'badge badge-error';
                badge.textContent = '探测失败';
                badge.title = (res && res.message) || '';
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
