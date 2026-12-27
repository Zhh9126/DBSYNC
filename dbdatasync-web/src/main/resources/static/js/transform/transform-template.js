/*
 * DBDataSync · 结构转换模板（Wave37-B）
 * 持久化字段类型映射与转换规则，迁移前复用。
 * 依赖全局 doPoster（framework.js）、jQuery 与 bootGrowl；动态内容均做 HTML 转义。
 */
(function () {
    'use strict';

    var state = {
        templates: [],
        current: null,
        applyReport: null
    };

    function el(id) {
        return document.getElementById(id);
    }

    /** HTML 转义（与全局 escapeHtml 语义一致），所有动态内容必须经过本函数 */
    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function toast(message, type) {
        if (typeof window.bootGrowl === 'function') {
            window.bootGrowl(message, type || 'success');
        }
    }

    /* ---------------- 左侧模板列表 ---------------- */

    function renderList() {
        var body = el('ttList');
        if (!body) return;
        if (!state.templates.length) {
            body.innerHTML = '<tr><td colspan="5" class="text-center">暂无模板。点击右上角“新建模板”开始创建。</td></tr>';
            return;
        }
        var html = '';
        state.templates.forEach(function (t) {
            var active = state.current && state.current.id === t.id;
            var count = (t.typeMappings || []).length;
            var click = 'ttSelect(\'' + esc(t.id) + '\')';
            var style = 'cursor:pointer;' + (active ? 'font-weight:bold;background:rgba(0,0,0,0.03);' : '');
            html += '<tr' + (active ? ' title="当前选中模板"' : '') + '>'
                + '<td style="' + style + '" onclick="' + click + '" title="' + esc(t.name || '') + '">' + esc(t.name || '') + '</td>'
                + '<td style="' + style + '" onclick="' + click + '">' + esc(t.sourceType || '') + ' → ' + esc(t.targetType || '') + '</td>'
                + '<td style="' + style + '" onclick="' + click + '">' + count + '</td>'
                + '<td style="' + style + '" onclick="' + click + '">' + esc(t.updatedAt || '') + '</td>'
                + '<td><button type="button" class="table-action-btn view" title="删除模板" onclick="ttRemove(\'' + esc(t.id) + '\')">'
                + '<i class="fa fa-trash-o"></i></button></td>'
                + '</tr>';
        });
        body.innerHTML = html;
    }

    /* ---------------- 映射表格 ---------------- */

    function rowHtml(m) {
        m = m || {};
        return '<tr>'
            + '<td><input class="form-input tt-map-src" type="text" maxlength="64" value="' + esc(m.sourceType || '')
            + '" placeholder="例如 VARCHAR(32)" autocomplete="off"></td>'
            + '<td><input class="form-input tt-map-dst" type="text" maxlength="64" value="' + esc(m.targetType || '')
            + '" placeholder="例如 TEXT" autocomplete="off"></td>'
            + '<td><input class="form-input tt-map-expr" type="text" maxlength="200" value="' + esc(m.expression || '')
            + '" placeholder="选填：转换表达式或 ConvertEnum 编码" autocomplete="off"></td>'
            + '<td class="text-center"><button type="button" class="table-action-btn view" title="删除该行" onclick="ttRemoveRow(this)">'
            + '<i class="fa fa-trash-o"></i></button></td>'
            + '</tr>';
    }

    function renderMappings(mappings) {
        var body = el('ttMappingBody');
        if (!body) return;
        var list = mappings || [];
        var html = '';
        for (var i = 0; i < list.length; i++) html += rowHtml(list[i]);
        if (!html) html = '<tr class="tt-map-empty"><td colspan="4" class="text-center">暂无映射行，点击“添加映射”或“内置建议”。</td></tr>';
        body.innerHTML = html;
        updateMappingCount();
    }

    function countMappingRows() {
        var body = el('ttMappingBody');
        if (!body) return 0;
        return body.querySelectorAll('input.tt-map-src').length;
    }

    function updateMappingCount() {
        var tag = el('ttMappingCount');
        if (tag) tag.textContent = countMappingRows() + ' 条映射';
    }

    /** 从表格行收集映射数组 [{sourceType, targetType, expression}] */
    function collectMappings() {
        var out = [];
        var body = el('ttMappingBody');
        if (!body) return out;
        var rows = body.querySelectorAll('tr');
        for (var i = 0; i < rows.length; i++) {
            var src = rows[i].querySelector('input.tt-map-src');
            var dst = rows[i].querySelector('input.tt-map-dst');
            if (!src || !dst) continue; // 占位行没有输入框
            var expr = rows[i].querySelector('input.tt-map-expr');
            out.push({
                sourceType: src.value.trim(),
                targetType: dst.value.trim(),
                expression: expr ? expr.value.trim() : ''
            });
        }
        return out;
    }

    /* ---------------- 表单 ---------------- */

    function fillForm(t) {
        t = t || {};
        if (el('ttId')) el('ttId').value = t.id || '';
        if (el('ttName')) el('ttName').value = t.name || '';
        if (el('ttDescription')) el('ttDescription').value = t.description || '';
        if (el('ttSourceType')) el('ttSourceType').value = t.sourceType || '';
        if (el('ttTargetType')) el('ttTargetType').value = t.targetType || '';
        renderMappings(t.typeMappings || []);
    }

    window.ttRefresh = function () {
        doPoster('/transform-template/list', {}, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '加载模板列表失败', 'danger');
                return;
            }
            state.templates = res.data || [];
            renderList();
        });
    };

    window.ttSelect = function (id) {
        if (!id) return;
        doPoster('/transform-template/get', { id: id }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '加载模板详情失败', 'danger');
                return;
            }
            state.current = res.data || null;
            fillForm(state.current);
            renderList();
        });
    };

    window.ttNew = function () {
        state.current = null;
        fillForm({});
        if (el('ttName')) el('ttName').focus();
    };

    window.ttSave = function () {
        var name = el('ttName') ? el('ttName').value.trim() : '';
        var sourceType = el('ttSourceType') ? el('ttSourceType').value.trim() : '';
        var targetType = el('ttTargetType') ? el('ttTargetType').value.trim() : '';
        // 前端先做必填提示，后端仍会兜底校验
        if (!name) { toast('请填写模板名称', 'warning'); return; }
        if (!sourceType) { toast('请填写源数据源类型', 'warning'); return; }
        if (!targetType) { toast('请填写目标数据源类型', 'warning'); return; }
        var mappings = collectMappings();
        for (var i = 0; i < mappings.length; i++) {
            if (!mappings[i].sourceType) { toast('第 ' + (i + 1) + ' 条映射缺少源字段类型', 'warning'); return; }
            if (!mappings[i].targetType) { toast('第 ' + (i + 1) + ' 条映射缺少目标字段类型', 'warning'); return; }
        }
        var params = {
            id: state.current ? (state.current.id || '') : '',
            name: name,
            description: el('ttDescription') ? el('ttDescription').value.trim() : '',
            sourceType: sourceType,
            targetType: targetType,
            typeMappings: JSON.stringify(mappings)
        };
        doPoster('/transform-template/save', params, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '保存模板失败', 'danger');
                return;
            }
            state.current = res.data || null;
            fillForm(state.current);
            toast('模板已保存', 'success');
            ttRefresh();
        });
    };

    window.ttRemove = function (id) {
        if (!id) return;
        var name = id;
        state.templates.forEach(function (t) {
            if (t.id === id) name = t.name || id;
        });
        if (!window.confirm('确定删除模板“' + name + '”？删除后不可恢复。')) return;
        doPoster('/transform-template/remove', { id: id }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '删除模板失败', 'danger');
                return;
            }
            if (state.current && state.current.id === id) {
                state.current = null;
                fillForm({});
            }
            toast('模板已删除', 'success');
            ttRefresh();
        });
    };

    window.ttAddRow = function () {
        var body = el('ttMappingBody');
        if (!body) return;
        var placeholder = body.querySelector('tr.tt-map-empty');
        if (placeholder) body.innerHTML = '';
        body.insertAdjacentHTML('beforeend', rowHtml({}));
        updateMappingCount();
        var inputs = body.querySelectorAll('input.tt-map-src');
        if (inputs.length) inputs[inputs.length - 1].focus();
    };

    window.ttRemoveRow = function (btn) {
        if (!btn) return;
        var tr = btn.closest ? btn.closest('tr') : null;
        if (tr && tr.parentNode) tr.parentNode.removeChild(tr);
        updateMappingCount();
    };

    window.ttApplyPreset = function () {
        var sourceType = el('ttSourceType') ? el('ttSourceType').value.trim() : '';
        var targetType = el('ttTargetType') ? el('ttTargetType').value.trim() : '';
        if (!sourceType || !targetType) {
            toast('请先填写源与目标数据源类型，再获取内置建议', 'warning');
            return;
        }
        doPoster('/transform-template/preview', { sourceType: sourceType, targetType: targetType }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '获取内置建议失败', 'danger');
                return;
            }
            var data = res.data || {};
            var mappings = data.typeMappings || [];
            renderMappings(mappings);
            if (!mappings.length) {
                toast('该组合暂无内置建议，请手动添加映射', 'warning');
            } else {
                toast('已按内置建议填充 ' + mappings.length + ' 条映射', 'success');
            }
        });
    };

    /* ---------------- 应用到任务（Wave38-A：匹配报告，只读） ---------------- */

    window.ttApply = function () {
        var panel = el('ttApplyPanel');
        if (!panel) return;
        panel.style.display = panel.style.display === 'none' ? '' : 'none';
        if (panel.style.display !== 'none' && el('ttApplyMappingId')) el('ttApplyMappingId').focus();
    };

    window.ttApplySubmit = function () {
        if (!state.current || !state.current.id) {
            toast('请先在左侧选择或保存一个模板', 'warning');
            return;
        }
        var mappingId = el('ttApplyMappingId') ? el('ttApplyMappingId').value.trim() : '';
        if (!mappingId) { toast('请填写同步任务 ID', 'warning'); return; }
        doPoster('/transform-template/apply', { mappingId: mappingId, templateId: state.current.id }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '生成匹配报告失败', 'danger');
                return;
            }
            renderApplyResult(res.data || {});
            toast('匹配报告已生成（未修改任务数据）', 'success');
        });
    };

    /** 渲染匹配报告：matched / unmatched 两组表格 + 汇总 badge，动态内容全 esc。 */
    function renderApplyResult(report) {
        var box = el('ttApplyResult');
        if (!box) return;
        state.applyReport = report || null;
        var matched = report.matched || [];
        var unmatched = report.unmatched || [];
        var summary = report.summary || {};
        var matchedCount = summary.matchedCount === undefined ? matched.length : summary.matchedCount;
        var unmatchedCount = summary.unmatchedCount === undefined ? unmatched.length : summary.unmatchedCount;
        // 可写标记：报告尚未写入（无 applied 字段）且任务/模板上下文齐全
        var committable = matchedCount > 0 && report.applied === undefined
            && !!report.mappingId && !!report.templateId;
        var html = '<div style="display:flex; gap:8px; align-items:center; flex-wrap:wrap; margin-bottom:8px;">'
            + '<span class="badge badge-success">匹配 ' + esc(matchedCount) + ' 个字段</span>'
            + '<span class="badge badge-error">未匹配 ' + esc(unmatchedCount) + ' 个字段</span>'
            + (committable
                ? '<button type="button" class="btn btn-primary" style="padding:2px 12px;" onclick="ttApplyCommit()">'
                    + '<i class="fa fa-check"></i> 确认写入转换配置</button>'
                : '')
            + '<span style="color:#888; font-size:12px;">' + (committable ? '可一键写入匹配字段的转换配置，未匹配字段不受影响。' : '仅匹配预览，请到字段转换页手动应用。') + '</span>'
            + '</div>';
        html += '<label class="form-label">匹配字段（可按模板转换）</label>';
        html += '<table class="table"><thead><tr><th>表名</th><th>字段</th><th>当前类型</th><th>建议目标类型</th><th>建议转换编码</th></tr></thead><tbody>';
        if (!matched.length) {
            html += '<tr><td colspan="5" class="text-center">无匹配字段</td></tr>';
        } else {
            matched.forEach(function (m) {
                html += '<tr><td>' + esc(m.tableName) + '</td><td>' + esc(m.columnName) + '</td>'
                    + '<td>' + esc(m.columnType) + '</td><td>' + esc(m.targetType) + '</td>'
                    + '<td>' + (m.expression ? esc(m.expression) : '-') + '</td></tr>';
            });
        }
        html += '</tbody></table>';
        html += '<label class="form-label" style="margin-top:12px;">未匹配字段（模板未覆盖）</label>';
        html += '<table class="table"><thead><tr><th>表名</th><th>字段</th><th>当前类型</th></tr></thead><tbody>';
        if (!unmatched.length) {
            html += '<tr><td colspan="3" class="text-center">无未匹配字段</td></tr>';
        } else {
            unmatched.forEach(function (m) {
                html += '<tr><td>' + esc(m.tableName) + '</td><td>' + esc(m.columnName) + '</td><td>' + esc(m.columnType) + '</td></tr>';
            });
        }
        html += '</tbody></table>';
        box.innerHTML = html;
    }

    /* ---------------- 确认写入（Wave39-B：匹配报告 → 任务字段转换配置） ---------------- */

    /** 确认写入：默认取最近一次匹配报告的 mappingId/templateId，也可显式传参。 */
    window.ttApplyCommit = function (mappingId, templateId) {
        var id = mappingId || (state.applyReport ? state.applyReport.mappingId : '');
        var tid = templateId || (state.applyReport ? state.applyReport.templateId : '');
        if (!id || !tid) {
            toast('请先生成匹配报告再确认写入', 'warning');
            return;
        }
        if (!window.confirm('确定把模板转换配置写入任务「' + id + '」的字段转换列表？同名字段的既有转换会被覆盖。')) return;
        doPoster('/transform-template/apply-commit', { mappingId: id, templateId: tid }, function (res) {
            if (!res || !res.success) {
                toast((res && res.message) || '写入转换配置失败', 'danger');
                return;
            }
            var data = res.data || {};
            if (!data.applied) {
                bootGrowl(data.message || '未写入任务配置', 'warning');
            } else {
                toast(data.message || '转换配置已写入', 'success');
            }
            renderCommitResult(data);
        });
    };

    /** 渲染写入结果：updated / skipped 两组表格 + 汇总，动态内容全 esc。 */
    function renderCommitResult(data) {
        var box = el('ttApplyResult');
        if (!box) return;
        state.applyReport = null;
        var updated = data.updated || [];
        var skipped = data.skipped || [];
        var html = '<div style="display:flex; gap:8px; align-items:center; flex-wrap:wrap; margin-bottom:8px;">'
            + '<span class="' + (data.applied ? 'badge badge-success' : 'badge badge-error') + '">'
            + (data.applied ? '已写入 ' + esc(updated.length) + ' 个字段' : '未写入') + '</span>'
            + (skipped.length ? '<span class="badge badge-warning">跳过 ' + esc(skipped.length) + ' 个字段</span>' : '')
            + '<span style="color:#888; font-size:12px;">' + esc(data.message || '') + '</span>'
            + '</div>';
        html += '<label class="form-label">已写入字段（任务字段转换列表）</label>';
        html += '<table class="table"><thead><tr><th>表名</th><th>字段</th><th>转换编码</th><th>转换名称</th><th>参数</th></tr></thead><tbody>';
        if (!updated.length) {
            html += '<tr><td colspan="5" class="text-center">无写入字段</td></tr>';
        } else {
            updated.forEach(function (u) {
                var c = u.convert || {};
                html += '<tr><td>' + esc(u.tableName) + '</td><td>' + esc(u.columnName) + '</td>'
                    + '<td>' + esc(c.convertCode || '-') + '</td><td>' + esc(c.convertName || '-') + '</td>'
                    + '<td>' + esc(c.args || '-') + '</td></tr>';
            });
        }
        html += '</tbody></table>';
        html += '<label class="form-label" style="margin-top:12px;">跳过字段（未写入）</label>';
        html += '<table class="table"><thead><tr><th>表名</th><th>字段</th><th>原因</th></tr></thead><tbody>';
        if (!skipped.length) {
            html += '<tr><td colspan="3" class="text-center">无跳过字段</td></tr>';
        } else {
            skipped.forEach(function (s) {
                html += '<tr><td>' + esc(s.tableName) + '</td><td>' + esc(s.columnName) + '</td><td>' + esc(s.reason || '-') + '</td></tr>';
            });
        }
        html += '</tbody></table>';
        if (!data.applied && data.export && data.export.length) {
            html += '<label class="form-label" style="margin-top:12px;">可粘贴的转换配置（复制到任务字段转换页手动应用）</label>';
            html += '<textarea class="form-input" rows="4" readonly style="width:100%; font-family:monospace; font-size:12px;">'
                + esc(JSON.stringify(data.export.map(function (u) { return u.convert; }))) + '</textarea>';
        }
        box.innerHTML = html;
    }

    /* ---------------- 初始化 ---------------- */

    $(function () {
        ttRefresh();
    });
})();
