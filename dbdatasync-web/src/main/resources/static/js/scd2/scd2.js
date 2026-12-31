/**
 * DBDataSync Copyright 2020-2026 All Rights Reserved.
 */
/* Wave193：SCD2 拉链管理页——预览 / 生成 DDL / 全量构建 / 增量同步（doPoster 调四个端点） */
(function () {
    'use strict';

    function val(id) {
        var el = document.getElementById(id);
        return el ? (el.value || '').trim() : '';
    }

    function renderResult(res) {
        var pre = document.getElementById('scdResult');
        var badge = document.getElementById('scdResultBadge');
        if (pre) {
            pre.textContent = JSON.stringify(res, null, 2);
        }
        if (badge) {
            if (res && res.success) {
                badge.className = 'panel-sub';
                badge.textContent = '成功 ' + new Date().toLocaleTimeString();
            } else {
                badge.className = 'panel-sub';
                badge.textContent = '失败：' + ((res && res.message) || '未知错误');
            }
            badge.style.display = 'inline';
        }
    }

    function loading(text) {
        var pre = document.getElementById('scdResult');
        if (pre) {
            pre.textContent = text || '执行中…';
        }
    }

    function commonParams() {
        return {
            connectorId: val('scdSrcConn'),
            database: val('scdSrcDb'),
            schema: val('scdSrcSchema'),
            table: val('scdTable'),
            limit: val('scdLimit') || '10'
        };
    }

    /** 预览：源表样本行 + 模拟拉链三列（首批全开链） */
    window.scd2Preview = function () {
        var p = commonParams();
        if (!p.connectorId || !p.table) {
            renderResult({ success: false, message: '请填写源连接器与源表名' });
            return;
        }
        loading('拉链形态预览中…');
        doPoster('/scd2/preview', p, renderResult);
    };

    /** 生成 DDL：蜈蚣形态目标表建表语句 */
    window.scd2Ddl = function () {
        var p = commonParams();
        if (!p.connectorId || !p.table) {
            renderResult({ success: false, message: '请填写源连接器与源表名' });
            return;
        }
        var targetTable = val('scdTgtTable');
        if (targetTable) {
            p.targetTable = targetTable;
        }
        loading('生成蜈蚣 DDL 中…');
        doPoster('/scd2/ddl', p, renderResult);
    };

    /** 全量构建：源全量 → 目标拉链表首批全开链 */
    window.scd2Build = function () {
        var p = {
            sourceConnectorId: val('scdSrcConn'),
            sourceDatabase: val('scdSrcDb'),
            sourceSchema: val('scdSrcSchema'),
            sourceTable: val('scdTable'),
            targetConnectorId: val('scdTgtConn'),
            targetDatabase: val('scdTgtDb'),
            targetTable: val('scdTgtTable')
        };
        if (!p.sourceConnectorId || !p.sourceTable || !p.targetConnectorId) {
            renderResult({ success: false, message: '请填写源/目标连接器与源表名' });
            return;
        }
        loading('全量构建中（建表 + 批量开链）…');
        doPoster('/scd2/build', p, renderResult);
    };

    /** 增量同步：rowHash 变更识别 → 封旧链 + 开新链 */
    window.scd2Sync = function () {
        var p = {
            sourceConnectorId: val('scdSrcConn'),
            sourceDatabase: val('scdSrcDb'),
            sourceSchema: val('scdSrcSchema'),
            sourceTable: val('scdTable'),
            targetConnectorId: val('scdTgtConn'),
            targetDatabase: val('scdTgtDb'),
            targetTable: val('scdTgtTable'),
            keyColumns: val('scdKeys')
        };
        if (!p.sourceConnectorId || !p.sourceTable || !p.targetConnectorId) {
            renderResult({ success: false, message: '请填写源/目标连接器与源表名' });
            return;
        }
        if (!p.keyColumns) {
            renderResult({ success: false, message: '增量同步需要业务主键列（如 id 或 id,code）' });
            return;
        }
        loading('增量拉链同步中（变更识别 + 封开链）…');
        doPoster('/scd2/sync', p, renderResult);
    };
})();
