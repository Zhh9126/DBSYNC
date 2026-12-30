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
if [ -n "$LOGFLAG" ]; then
  mkdir -p "$LOGDIR"
  echo "$(date '+%Y-%m-%d %H:%M:%S') $VERDICT fail=$TOTAL_FAIL disk=${USE}% ext=kb:$EXTKB,my:$EXTMY,rd:$EXTRD,ora170:$EXTO170,ora171:$EXTO171" >> "$HISTORY"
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
  echo "  趋势: 累计 $(grep -c . "$HISTORY") 次 / 连续失败 $STREAK / 磁盘 ${DP:-?}% -> ${DC:-?}% / 外部源 $(tail -1 "$HISTORY" | grep -o 'ext=[^ ]*')"
fi
exit $TOTAL_FAIL
