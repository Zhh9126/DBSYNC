#!/bin/bash
# 一键四重巡检（Wave135 合流；Wave136 服务自愈；Wave139 四段；Wave141 磁盘水位 + 巡检历史落盘）
# 用法：bash tools/all_check.sh [--quick 跳过 js / --keep 五环保留资产 / --log 结果落盘历史]
# 判定：四段全过输出 ALL_CHECK_PASS，任一失败输出 ALL_CHECK_FAILURE（退出码=累计失败数）
set -u
ROOT="/datasync/DBSYNC"
LOGDIR="/datasync/run-wave32/logs"
HISTORY="$LOGDIR/all_check_history.log"
cd "$ROOT"
QUICK=""; KEEP=""; LOGFLAG=""
for a in "$@"; do
  case "$a" in
    --quick) QUICK="--quick" ;;
    --keep)  KEEP="--keep" ;;
    --log)   LOGFLAG=1 ;;
  esac
done
TOTAL_FAIL=0

echo "######## 0/5 服务健康（自愈） ########"
code=$(curl -s -o /dev/null -w "%{http_code}" --max-time 5 http://127.0.0.1:18686/login.html)
if [ "$code" != "200" ]; then
  echo "  服务不可达（$code）——按标准命令自动拉起"
  pkill -f "[s]pring-boot:run" 2>/dev/null; sleep 2; pkill -9 -f "[d]bdatasync-web/target" 2>/dev/null; sleep 2
  setsid nohup mvn -B -s /tmp/mvn-settings.xml -f dbdatasync-web/pom.xml spring-boot:run -DskipTests -Dskip.spotless=true -Dspring-boot.run.workingDirectory=/datasync/run-wave32 -Dspring-boot.run.arguments=--spring.config.location=file:/datasync/run-wave32/conf/application.properties > /tmp/dbsync-boot.log 2>&1 < /dev/null &
  # 等待就绪（最多 90 秒）
  ok=0
  for i in $(seq 1 18); do
    sleep 5
    c=$(curl -s -o /dev/null -w "%{http_code}" --max-time 3 http://127.0.0.1:18686/login.html)
    [ "$c" = "200" ] && ok=1 && break
  done
  if [ $ok -eq 1 ]; then
    echo "  [OK] 服务自愈成功（已拉起并就绪）"
  else
    echo "  [FAIL] 服务自愈失败（拉起后 90 秒仍未就绪——请人工检查 /tmp/dbsync-boot.log）"
    TOTAL_FAIL=$((TOTAL_FAIL + 1))
    if [ -n "$LOGFLAG" ]; then
      mkdir -p "$LOGDIR"
      echo "$(date '+%Y-%m-%d %H:%M:%S') ALL_CHECK_FAILURE service_unhealed" >> "$HISTORY"
    fi
    echo "######## 巡检中止（服务不可用） ########"
    echo "ALL_CHECK_FAILURE"
    exit $TOTAL_FAIL
  fi
else
  echo "  [OK] 服务健康（$code）"
fi

echo ""
echo "######## 0.5/5 磁盘水位检查（Wave141） ########"
USE=$(df / | tail -1 | awk '{print int($5)}')
if [ "$USE" -ge 97 ]; then
  echo "  [FAIL] 磁盘水位 ${USE}% >= 97%——请清理（find /datasync/DBSYNC -name '*.tmp' -delete / 旧日志）"
  TOTAL_FAIL=$((TOTAL_FAIL + 1))
else
  echo "  [OK] 磁盘水位 ${USE}%（< 97%）"
fi

echo ""
echo "######## 0.9/5 外部数据源探测（Wave154/164——可达性记录，不计入失败） ########"
# 170 网段三端口（Kingbase/MySQL/Redis）+ Oracle 双实例（Wave164：170-standby/171-primary——Wave158/159 真机依赖）
# 连续多轮中断已证明外部依赖不应计入平台健康；巡检记录可达性供历史回看，恢复时输出醒目提示
EXTKB=$(timeout 4 bash -c "echo > /dev/tcp/192.168.220.170/54321" 2>/dev/null && echo "OK" || echo "FAIL")
EXTMY=$(timeout 4 bash -c "echo > /dev/tcp/192.168.220.170/3306" 2>/dev/null && echo "OK" || echo "FAIL")
EXTRD=$(timeout 4 bash -c "echo > /dev/tcp/192.168.220.170/6389" 2>/dev/null && echo "OK" || echo "FAIL")
EXTO170=$(timeout 4 bash -c "echo > /dev/tcp/192.168.220.170/1521" 2>/dev/null && echo "OK" || echo "FAIL")
EXTO171=$(timeout 4 bash -c "echo > /dev/tcp/192.168.220.171/1521" 2>/dev/null && echo "OK" || echo "FAIL")
echo "  外部数据源: 170(kb=$EXTKB my=$EXTMY rd=$EXTRD ora=$EXTO170) 171(ora=$EXTO171)（可达性记录——外部依赖不计入平台健康失败）"
if [ "$EXTKB" = "OK" ] || [ "$EXTMY" = "OK" ]; then
  echo "  EXTERNAL_SOURCE_RECOVERED——170 可达：可执行顺延真机任务（Oracle 真机回归/Timing 增量复验）"
fi
if [ "$EXTO171" = "OK" ] && [ "$EXTO170" != "OK" ]; then
  echo "  ORACLE_171_ONLY——171-primary 可达（170-standby 不可达/ORA-01033 常态）：Oracle 真机任务走 171"
fi

echo ""
echo "######## 0.65/5 入仓链路运维（Wave214——数仓三链路健康摘要，记录不计入失败） ########"
# 入仓链路三数据源（run-wave32/data——平台自身落盘，无外部依赖；列表均按旧→新追加，取最后一条为最新）：
# ① SCD2 物化执行历史（Wave213 warehouse-scd2-material-runs.json——最近执行/行数）
# ② 质量报告轮次（Wave208 warehouse-quality-reports.json——最近报告/失败规则）
# ③ 指标执行历史（Wave210 warehouse-metric-queries.json——最近查询/耗时）
WH_DATA=/datasync/run-wave32/data
if [ -f "$WH_DATA/warehouse-scd2-material-runs.json" ]; then
  MAT_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-scd2-material-runs.json', encoding='utf-8'))
    runs = d.get('runs') or []
    if runs:
        r = runs[-1]
        ts = datetime.datetime.fromtimestamp(r.get('executedAt', 0) / 1000).strftime('%m-%d %H:%M')
        detail = 'rows={}'.format(r.get('insertRows')) if r.get('insertRows') is not None else 'new={} changed={}'.format(r.get('newCount', 0), r.get('changedCount', 0))
        print('runs={} last={} model={} strategy={} {} dur={}ms'.format(len(runs), ts, r.get('modelName', '-'), r.get('strategy', '-'), detail, r.get('durationMs', 0)))
    else:
        print('runs=0')
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  SCD2 物化: $MAT_SUM"
else
  echo "  SCD2 物化: 尚无执行历史"
fi
if [ -f "$WH_DATA/warehouse-quality-reports.json" ]; then
  QR_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-quality-reports.json', encoding='utf-8'))
    rounds = d.get('rounds') or []
    if rounds:
        r = rounds[-1]
        ts = datetime.datetime.fromtimestamp(r.get('runAt', 0) / 1000).strftime('%m-%d %H:%M')
        print('rounds={} last={} models={} fail={}'.format(len(rounds), ts, r.get('modelCount', len(r.get('models') or [])), r.get('failCount', 0)))
    else:
        print('rounds=0')
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  质量报告: $QR_SUM"
else
  echo "  质量报告: 尚无历史"
fi
if [ -f "$WH_DATA/warehouse-quality-alerts.json" ]; then
  QA_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-quality-alerts.json', encoding='utf-8'))
    cfg = d.get('config') or {}
    alerts = d.get('alerts') or []
    last_read = d.get('lastReadAt') or 0
    unread = sum(1 for a in alerts if (a.get('notifyAt') or 0) > last_read)
    if alerts:
        a = alerts[-1]
        ts = datetime.datetime.fromtimestamp(a.get('notifyAt', 0) / 1000).strftime('%m-%d %H:%M')
        print('alerts={} unread={} threshold={} consecutiveFail={} window={} last={} {} [{}]'.format(
            len(alerts), unread, cfg.get('passRateThreshold', '-'), cfg.get('consecutiveFailThreshold', '-'),
            cfg.get('window', '-'), ts, a.get('type', '-'), a.get('level', '-')))
    else:
        print('alerts=0 unread=0 threshold={} consecutiveFail={} window={}'.format(
            cfg.get('passRateThreshold', '-'), cfg.get('consecutiveFailThreshold', '-'), cfg.get('window', '-')))
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  质量报告告警: $QA_SUM"
else
  echo "  质量报告告警: 尚无告警历史"
fi
if [ -f "$WH_DATA/warehouse-metric-queries.json" ]; then
  MET_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-metric-queries.json', encoding='utf-8'))
    runs = d.get('runs') or []
    if runs:
        r = runs[-1]
        ts = datetime.datetime.fromtimestamp(r.get('executedAt', 0) / 1000).strftime('%m-%d %H:%M')
        print('runs={} last={} metric={} rows={} dur={}ms'.format(len(runs), ts, r.get('metricName', '-'), r.get('rowCount', 0), r.get('durationMs', 0)))
    else:
        print('runs=0')
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  指标执行: $MET_SUM"
else
  echo "  指标执行: 尚无历史"
fi
# Wave219：表数据追踪定时轮询摘要（warehouse-tracker-schedule.json——配置 + 最近轮次）
if [ -f "$WH_DATA/warehouse-tracker-schedule.json" ]; then
  TRK_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-tracker-schedule.json', encoding='utf-8'))
    rounds = d.get('rounds') or []
    keys = d.get('targetKeys') or []
    state = 'enabled' if d.get('enabled') else 'disabled'
    tgt = len(keys) if keys else 'all'
    if rounds:
        r = rounds[0]
        ts = datetime.datetime.fromtimestamp(r.get('pollAt', 0) / 1000).strftime('%m-%d %H:%M')
        print('{} interval={}m targets={} rounds={} last={} collected={} major={} minor={} none={} baseline={}'.format(state, d.get('intervalMinutes', 30), tgt, len(rounds), ts, r.get('collectedCount', 0), r.get('majorCount', 0), r.get('minorCount', 0), r.get('noneCount', 0), r.get('baselineCount', 0)))
    else:
        print('{} interval={}m targets={} rounds=0'.format(state, d.get('intervalMinutes', 30), tgt))
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  表数据追踪: $TRK_SUM"
else
  echo "  表数据追踪: 尚无定时轮询配置"
fi
# Wave220：表数据追踪变更通知摘要（warehouse-tracker-notify.json——通知箱 + 未读 + 冷却）
if [ -f "$WH_DATA/warehouse-tracker-notify.json" ]; then
  TRKN_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-tracker-notify.json', encoding='utf-8'))
    ns = d.get('notifications') or []
    state = 'enabled' if d.get('enabled') else 'disabled'
    read_at = d.get('lastReadAt') or 0
    unread = sum(1 for n in ns if (n.get('notifyAt') or 0) > read_at)
    data_change = sum(1 for n in ns if n.get('type') == 'DATA_CHANGE')
    settled = sum(1 for n in ns if n.get('type') == 'CHANGE_SETTLED')
    if ns:
        last = max((n.get('notifyAt') or 0) for n in ns)
        ts = datetime.datetime.fromtimestamp(last / 1000).strftime('%m-%d %H:%M') if last else '-'
        print('{} cooldown={} notices={} dataChange={} settled={} unread={} last={}'.format(state, d.get('cooldownRounds', 3), len(ns), data_change, settled, unread, ts))
    else:
        print('{} cooldown={} notices=0'.format(state, d.get('cooldownRounds', 3)))
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  表数据追踪通知: $TRKN_SUM"
else
  echo "  表数据追踪通知: 尚无变更通知记录"
fi
# Wave223：SQL 建模调度摘要（warehouse-sql-schedule.json + warehouse-sql-models.json——模型登记数 + 最近轮次）
if [ -f "$WH_DATA/warehouse-sql-schedule.json" ]; then
  SQLMD_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-sql-schedule.json', encoding='utf-8'))
    rounds = d.get('rounds') or []
    model_count = 0
    scd2_count = 0
    try:
        m = json.load(io.open('$WH_DATA/warehouse-sql-models.json', encoding='utf-8'))
        ml = m.get('models') or []
        model_count = len(ml)
        scd2_count = sum(1 for x in ml if str(x.get('materialization', '')).upper() == 'SCD2')
    except Exception:
        pass
    state = 'enabled' if d.get('enabled') else 'disabled'
    tgts = d.get('targetModels') or []
    tgt = len(tgts) if tgts else 'all'
    if rounds:
        r = rounds[0]
        ts = datetime.datetime.fromtimestamp(r.get('runAt', 0) / 1000).strftime('%m-%d %H:%M')
        print('{} interval={}m models={} scd2={} targets={} rounds={} last={} success={} failed={} skipped={}'.format(state, d.get('intervalMinutes', 60), model_count, scd2_count, tgt, len(rounds), ts, r.get('successCount', 0), r.get('failedCount', 0), r.get('skippedCount', 0)))
    else:
        print('{} interval={}m models={} scd2={} targets={} rounds=0'.format(state, d.get('intervalMinutes', 60), model_count, scd2_count, tgt))
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  SQL 建模调度: $SQLMD_SUM"
else
  echo "  SQL 建模调度: 尚无调度配置"
fi

# Wave225：列级血缘快照摘要（warehouse-column-lineage.json——模型数 / 列数 / 未解析 + 保存时间）
if [ -f "$WH_DATA/warehouse-column-lineage.json" ]; then
  CLN_SUM=$(python3 -c "
import json, io, datetime
try:
    d = json.load(io.open('$WH_DATA/warehouse-column-lineage.json', encoding='utf-8'))
    ts = datetime.datetime.fromtimestamp((d.get('savedAt') or 0) / 1000).strftime('%m-%d %H:%M')
    print('saved={} models={} columns={} unresolved={}'.format(ts, d.get('modelCount', 0), d.get('columnCount', 0), d.get('unresolvedTotal', 0)))
except Exception:
    print('解析失败')
" 2>/dev/null)
  echo "  列级血缘快照: $CLN_SUM"
else
  echo "  列级血缘快照: 尚无血缘快照"
fi

# Wave228：通知中心三源聚合摘要（入仓告警 + 表数据追踪 + 质量告警——total / unread / 分源 + 最近时间）
NTC_SUM=$(python3 -c "
import json, io, datetime
def load(fn):
    try:
        d = json.load(io.open('$WH_DATA/' + fn, encoding='utf-8'))
        ns = d.get('notifications') or []
        read_at = d.get('lastReadAt') or 0
        unread = sum(1 for n in ns if (n.get('notifyAt') or n.get('occurredAt') or 0) > read_at)
        last = max([(n.get('notifyAt') or n.get('occurredAt') or 0) for n in ns] or [0])
        return len(ns), unread, last
    except Exception:
        return 0, 0, 0
try:
    a = load('warehouse-ingest-ops-notifications.json')
    b = load('warehouse-tracker-notify.json')
    c = load('warehouse-quality-notify.json')
    total = a[0] + b[0] + c[0]
    unread = a[1] + b[1] + c[1]
    last = max(a[2], b[2], c[2])
    ts = datetime.datetime.fromtimestamp(last / 1000).strftime('%m-%d %H:%M') if last else '-'
    print('total={} unread={} ingest={} tracker={} quality={} last={}'.format(total, unread, a[0], b[0], c[0], ts))
except Exception:
    print('解析失败')
" 2>/dev/null)
echo "  通知中心: $NTC_SUM"

# Wave229：通知渠道统一配置摘要（统一渠道模式 + 三源独立配置计数——仅记录不计失败）
NCH_SUM=$(python3 -c "
import json, io
def ex(fn):
    try:
        d = json.load(io.open('$WH_DATA/' + fn, encoding='utf-8'))
        return d if isinstance(d, dict) else {}
    except Exception:
        return {}
def has_url(c):
    return bool((c or {}).get('url', '').strip()) if isinstance(c, dict) else False
try:
    ing = ex('warehouse-webhook.json')
    trk = ex('warehouse-tracker-webhook.json')
    qal = ex('warehouse-quality-notify.json').get('webhook') or {}
    uni = ex('warehouse-notify-channel.json')
    own = sum(1 for c in (ing, trk, qal) if has_url(c))
    if uni:
        chs = ','.join(uni.get('channels') or [])
        print('unified={} mode={} channels={} own={}/3'.format('on' if uni.get('enabled', True) else 'off', uni.get('mode', 'INDEPENDENT'), chs or 'all', own))
    else:
        print('unified=none mode=INDEPENDENT own={}/3'.format(own))
except Exception:
    print('解析失败')
" 2>/dev/null)
echo "  通知渠道: $NCH_SUM"

# Wave217：数仓能力全景（六域聚合播报——调用 /warehouse/landscape/summary）
LS_COOKIE=/tmp/.whls.$$
curl -s -c "$LS_COOKIE" -o /dev/null -d "username=admin&password=admin" http://127.0.0.1:18686/login 2>/dev/null
LS_RESP=$(curl -s -b "$LS_COOKIE" --max-time 10 -d "" http://127.0.0.1:18686/warehouse/landscape/summary 2>/dev/null)
rm -f "$LS_COOKIE"
LS_LINE=$(echo "$LS_RESP" | python3 -c "
import sys, json
try:
    d = json.load(sys.stdin)
    if d.get('success'):
        print((d.get('data') or {}).get('summaryLine') or '数仓全景：暂无数据')
    else:
        print('WARN 全景端点返回异常')
except Exception:
    print('WARN 全景端点返回异常')" 2>/dev/null)
echo "  $LS_LINE"

echo ""
echo "######## 0.6/5 性能基线状态（Wave173——基线摘要 + 新鲜度护栏，不计入失败） ########"
# perf_baseline.log（Wave168 工具）最后一条：吞吐摘要 + 距今超过 7 天提示重跑（STALE 不计 FAIL——信息护栏）
PERF_LOG=/datasync/run-wave32/logs/perf_baseline.log
if [ -f "$PERF_LOG" ] && [ -s "$PERF_LOG" ]; then
  LAST_PERF=$(tail -1 "$PERF_LOG")
  PERF_TS=$(echo "$LAST_PERF" | grep -o '^[0-9-]* [0-9:]*' | head -1)
  PERF_TP=$(echo "$LAST_PERF" | grep -o 'throughput=[0-9]*rows/s' | head -1)
  PERF_MED=$(echo "$LAST_PERF" | grep -o 'median=[0-9]*ms' | head -1)
  if [ -n "$PERF_TS" ]; then
    PERF_AGE=$(( ( $(date +%s) - $(date -d "$PERF_TS" +%s) ) / 86400 ))
    echo "  性能基线: $PERF_MED / $PERF_TP（记录于 $PERF_TS，$PERF_AGE 天前，共 $(grep -c . "$PERF_LOG") 条历史）"
    if [ "$PERF_AGE" -gt 7 ]; then
      echo "  PERF_BASELINE_STALE——基线已 $PERF_AGE 天未更新：建议重跑 bash tools/perf_baseline.sh（性能回归检测）"
    fi
  else
    echo "  性能基线: 最后一条格式异常（$LAST_PERF）"
  fi
else
  echo "  性能基线: 尚无记录——首次运行 bash tools/perf_baseline.sh 建立基线"
fi

echo ""
echo "######## 0.7/5 错误日志增量（Wave180——两次巡检间 error.log 新增，不计入失败） ########"
# 错误率观察面：增量提示人工查看（错误内容各异，巡检不做语义判断——外部依赖中断期连接失败会暴增，属背景噪声）
ERRLOG=/datasync/run-wave32/logs/error.log
ERRSTATE=/datasync/run-wave32/logs/.errln.state
if [ -f "$ERRLOG" ]; then
  ERRNOW=$(wc -l < "$ERRLOG" | tr -d ' ')
  if [ -f "$ERRSTATE" ]; then
    ERRLAST=$(cat "$ERRSTATE" | tr -d ' ')
    ERRDELTA=$(( ERRNOW - ERRLAST ))
    echo "  错误日志: 当前 ${ERRNOW} 行（上次巡检后新增 ${ERRDELTA} 行）"
    if [ "$ERRDELTA" -gt 200 ]; then
      echo "  [WARN] 巡检间隔内错误新增 ${ERRDELTA} 行——建议查看 error.log（外部依赖中断或异常风暴时会出现）"
    fi
  else
    echo "  错误日志: 当前 ${ERRNOW} 行（首次记录基线）"
  fi
  echo "$ERRNOW" > "$ERRSTATE"
  # Wave184：错误日志轮转（>40000 行时——旧档 error.log.1 归档 + 本体截断保留最近 1000 行，
  # state 同步重置——防外部长期中断期错误刷屏导致日志无限增长）
  if [ "$ERRNOW" -gt 40000 ]; then
    cp "$ERRLOG" "$ERRLOG.1"
    tail -1000 "$ERRLOG.1" > "$ERRLOG.tmp" && mv "$ERRLOG.tmp" "$ERRLOG"
    ERRNOW2=$(wc -l < "$ERRLOG" | tr -d ' ')
    echo "$ERRNOW2" > "$ERRSTATE"
    echo "  [ROTATE] error.log 已轮转（归档 ${ERRNOW} 行到 error.log.1，本体保留最近 ${ERRNOW2} 行）"
  fi
  # Wave182：错误模式 top3（尾部 500 行采样——常见异常模式归并，运维可读性）
  ERRTOP=$(tail -500 "$ERRLOG" | grep -oE "(too many clients already|Connection to [0-9.:]+ refused|connect timed out|ORA-[0-9]+|KSQLException|PSQLException|ConnectException|SocketTimeoutException|BizException)" | sort | uniq -c | sort -rn | head -3)
  if [ -n "$ERRTOP" ]; then
    echo "  错误模式 top3（近 500 行）:"
    echo "$ERRTOP" | sed 's/^/    /'
  fi
else
  echo "  错误日志: error.log 不存在（尚无错误记录）"
fi

echo ""
echo "######## 0.8/5 数仓质量规则状态（Wave208——最近一轮质量轮询，不计入失败） ########"
# 质量观察面：定时质量轮询（默认 30 分钟一轮）最近一轮摘要——数据质量是业务语义，
# FAIL 不计平台失败（与 0.9 段外部源同理）；API 不可达也不计（服务健康由 0/5 段兜底）
QC_COOKIE=/tmp/.whq.$$
curl -s -c "$QC_COOKIE" -o /dev/null -d "username=admin&password=admin" http://127.0.0.1:18686/login 2>/dev/null
QC_RESP=$(curl -s -b "$QC_COOKIE" --max-time 10 -d "limit=1" http://127.0.0.1:18686/warehouse/quality/reports 2>/dev/null)
rm -f "$QC_COOKIE"
QC_SUMMARY=$(echo "$QC_RESP" | python3 -c "
import sys, json, time
try:
    d = json.load(sys.stdin)
except Exception:
    print('WARN 质量报告端点返回异常'); sys.exit(0)
if not d.get('success'):
    print('WARN 质量报告端点失败: ' + str(d.get('message'))); sys.exit(0)
data = d.get('data') or {}
latest = data.get('latest')
total = data.get('total') or 0
if not latest:
    print('未配置质量绑定或尚无质量轮询（历史 ' + str(total) + ' 轮）'); sys.exit(0)
ts = latest.get('runAt') or 0
when = time.strftime('%Y-%m-%d %H:%M', time.localtime(ts / 1000.0)) if ts else '?'
print('模型 ' + str(latest.get('modelCount')) + ' 个 · 检查 ' + str(latest.get('checkCount'))
    + ' 条 · 通过 ' + str(latest.get('passCount')) + ' · 失败 ' + str(latest.get('failCount'))
    + ' · 结论 ' + ('PASS' if latest.get('allPass') else 'FAIL')
    + '（runAt ' + when + '，历史 ' + str(total) + ' 轮）')" 2>/dev/null)
echo "  数仓质量: ${QC_SUMMARY:-WARN 质量报告解析失败}"
QUALITY_LINE=$(echo "$QC_SUMMARY" | grep -o '模型 [0-9]* 个 · 检查 [0-9]* 条 · 通过 [0-9]* · 失败 [0-9]*' | head -1)

echo ""
echo "######## 0.85/5 入仓链路运维状态（Wave214——入仓任务延迟/告警/异常恢复，不计入失败） ########"
# 入仓运维观察面：入仓监控项延迟定级（OK/WARN/CRITICAL/UNKNOWN）+ 告警/异常恢复判定（对照上一轮快照）——
# 延迟告警属业务语义，不计平台失败（与 0.8 段质量播报同理）；API 不可达也不计（服务健康由 0/5 段兜底）
IO_COOKIE=/tmp/.whio.$$
curl -s -c "$IO_COOKIE" -o /dev/null -d "username=admin&password=admin" http://127.0.0.1:18686/login 2>/dev/null
IO_RESP=$(curl -s -b "$IO_COOKIE" --max-time 10 -d "keyword=" http://127.0.0.1:18686/warehouse/ingest-ops/status 2>/dev/null)
rm -f "$IO_COOKIE"
IO_SUMMARY=$(echo "$IO_RESP" | python3 -c "
import sys, json
try:
    d = json.load(sys.stdin)
except Exception:
    print('WARN 入仓运维端点返回异常'); sys.exit(0)
if not d.get('success'):
    print('WARN 入仓运维端点失败: ' + str(d.get('message'))); sys.exit(0)
data = d.get('data') or {}
print(data.get('summaryLine') or '未配置入仓监控项')
print('新增告警 %d 项 · 持续告警 %d 项 · 异常恢复 %d 项（任务目录 %d 个）' % (
    data.get('newAlertCount') or 0, data.get('ongoingAlertCount') or 0,
    data.get('recoveredCount') or 0, data.get('catalogTaskCount') or 0))" 2>/dev/null)
echo "  入仓链路: $(echo "$IO_SUMMARY" | head -1)"
echo "$IO_SUMMARY" | tail -n +2 | sed 's/^/    /'
INGEST_LINE=$(echo "$IO_SUMMARY" | head -1)

echo ""
echo "######## 1/5 站点巡检 ########"
bash tools/site_inspect.sh $QUICK
RC=$?
[ $RC -gt 0 ] && echo "  >> 站点巡检失败（$RC）"
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 2/5 五环链路回归 ########"
bash tools/regression_five_ring.sh $KEEP
RC=$?
[ $RC -gt 0 ] && echo "  >> 五环回归失败（$RC）"
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 3/5 文档门禁 ########"
python3 tools/check_manual_sync.py > /tmp/all_check_gate.txt 2>&1
RC=$?
grep -E "通过|OK" /tmp/all_check_gate.txt | tail -2
[ $RC -gt 0 ] && echo "  >> 文档门禁失败（$RC）"
rm -f /tmp/all_check_gate.txt
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 4/5 文档双索引交叉校验 ########"
bash tools/check_doc_index.sh
RC=$?
[ $RC -gt 0 ] && echo "  >> 双索引校验失败（$RC）"
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 汇总: 累计失败 $TOTAL_FAIL ########"
if [ $TOTAL_FAIL -eq 0 ]; then
  VERDICT="ALL_CHECK_PASS"
else
  VERDICT="ALL_CHECK_FAILURE"
fi
echo "$VERDICT"
# Wave141：巡检历史落盘（--log 时追加时间戳判定行——基线固化，供趋势回看）
# Wave178：历史行追加 JVM 摘要（heap/cpu——长期趋势回看，内存缓慢泄漏检测）
if [ -n "$LOGFLAG" ]; then
  mkdir -p "$LOGDIR"
  JVMHP=0; JVMCP=0
  JVMH_TMP=$(curl -s -b /dev/null --max-time 3 -o /dev/null -w "" 2>/dev/null; curl -s -c /tmp/.allck.$$ -o /dev/null -d "username=admin&password=admin" http://127.0.0.1:18686/login 2>/dev/null && \
    { curl -s -b /tmp/.allck.$$ --max-time 3 "http://127.0.0.1:18686/actuator/metrics/jvm.memory.used?tag=area:heap" 2>/dev/null; echo; curl -s -b /tmp/.allck.$$ --max-time 3 "http://127.0.0.1:18686/actuator/metrics/jvm.memory.max?tag=area:heap" 2>/dev/null; echo; curl -s -b /tmp/.allck.$$ --max-time 3 "http://127.0.0.1:18686/actuator/metrics/system.cpu.usage" 2>/dev/null; } 2>/dev/null)
  rm -f /tmp/.allck.$$
  JVMHP=$(echo "$JVMH_TMP" | python3 -c "
import sys
vals = []
for line in sys.stdin:
    line = line.strip()
    if line.startswith('{'):
        import json
        try:
            m = json.loads(line).get('measurements') or []
            vals.append(m[0].get('value') or 0 if m else 0)
        except Exception:
            vals.append(0)
if len(vals) >= 3 and vals[1] > 0:
    print(int(round(100.0 * vals[0] / vals[1])))
else:
    print(0)" 2>/dev/null)
  JVMCP=$(echo "$JVMH_TMP" | python3 -c "
import sys, json
last = ''
for line in sys.stdin:
    if line.strip().startswith('{'):
        last = line
try:
    m = json.loads(last).get('measurements') or []
    print(int(round(100.0 * (m[0].get('value') or 0))) if m else 0)
except Exception:
    print(0)" 2>/dev/null)
  echo "$(date '+%Y-%m-%d %H:%M:%S') $VERDICT fail=$TOTAL_FAIL disk=${USE}% ext=kb:$EXTKB,my:$EXTMY,rd:$EXTRD,ora170:$EXTO170,ora171:$EXTO171 jvm=heap:${JVMHP:-0}%,cpu:${JVMCP:-0}% quality:\"${QUALITY_LINE:-none}\" ingest:\"${INGEST_LINE:-none}\"" >> "$HISTORY"
  echo "  [LOG] 已记录 $HISTORY"
fi
# Wave143：巡检后自动输出趋势摘要（连续失败与磁盘水位趋势——check_history_trend 简版）
if [ -f "$HISTORY" ]; then
  STREAK=0
  while read -r hline; do
    case "$hline" in
      *ALL_CHECK_FAILURE*) STREAK=$((STREAK+1)) ;;
      *) break ;;
    esac
  done <<EOF
$(tac "$HISTORY" 2>/dev/null || tail -r "$HISTORY")
EOF
  D2=$(grep -o 'disk=[0-9]*%' "$HISTORY" | tail -2 | grep -o '[0-9]*')
  DP=$(echo "$D2" | head -1); DC=$(echo "$D2" | tail -1)
  echo "  趋势: 累计 $(grep -c . "$HISTORY") 次 / 连续失败 $STREAK / 磁盘 ${DP:-?}% -> ${DC:-?}% / 外部源 $(tail -1 "$HISTORY" | grep -o 'ext=[^ ]*') / $(tail -1 "$HISTORY" | grep -o 'jvm=[^ ]*' || echo jvm=N/A)"
fi
exit $TOTAL_FAIL
