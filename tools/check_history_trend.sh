#!/bin/bash
# 巡检历史趋势消费（Wave142——读取 all_check_history.log 输出趋势与告警判定）
# 用法：bash tools/check_history_trend.sh [行数，默认 20]
# 判定：连续失败 >=3 告警 FAIL；磁盘水位连续上升且最新 >=96% 告警 WARN（退出码仍 0，FAIL 才非 0）
set -u
ROOT="/datasync/DBSYNC"
HISTORY="/datasync/run-wave32/logs/all_check_history.log"
N="${1:-20}"
cd "$ROOT"

echo "== 巡检历史趋势消费 =="
if [ ! -f "$HISTORY" ]; then
  echo "  历史文件不存在（先执行 all_check.sh --log 建立）"
  echo "HISTORY_EMPTY"
  exit 0
fi

TOTAL=$(grep -c . "$HISTORY")
echo "  历史总次数: $TOTAL（展示最近 $N）"

# 1) 最近 N 次
tail -n "$N" "$HISTORY" | sed 's/^/    /'

# 2) 统计
PASSN=$(grep -c "ALL_CHECK_PASS" "$HISTORY")
FAILN=$(grep -c "ALL_CHECK_FAILURE" "$HISTORY")
echo "  累计: PASS=$PASSN FAIL=$FAILN"

# 3) 连续失败计数（从尾部连续 FAIL）
STREAK=0
while read -r line; do
  case "$line" in
    *ALL_CHECK_FAILURE*) STREAK=$((STREAK+1)) ;;
    *) break ;;
  esac
done <<EOF
$(tac "$HISTORY" 2>/dev/null || tail -r "$HISTORY")
EOF
echo "  当前连续失败: $STREAK"

# 4) 磁盘水位趋势（最近两次对比）
LAST2=$(grep -o 'disk=[0-9]*%' "$HISTORY" | tail -2 | grep -o '[0-9]*')
PREV=$(echo "$LAST2" | head -1)
CUR=$(echo "$LAST2" | tail -1)
if [ -n "$PREV" ] && [ -n "$CUR" ]; then
  echo "  磁盘水位: 上次 ${PREV}% -> 本次 ${CUR}%（$((CUR - PREV))）"
  if [ "$CUR" -ge 96 ] && [ "$CUR" -gt "$PREV" ]; then
    echo "  [WARN] 磁盘水位高企且仍在上升——建议清理（find /datasync/DBSYNC -name '*.tmp' -delete）"
  fi
fi

# 4.5) 外部源状态变迁（Wave176——历史回看视角：中断 → 恢复事件提醒）
# ext 字段逐端口对比最近两条：FAIL → OK 输出恢复提醒（与 all_check 巡检时的 RECOVERED 输出互补）
LAST_EXT2=$(grep -o 'ext=[^ ]*' "$HISTORY" | tail -2)
PREV_EXT=$(echo "$LAST_EXT2" | head -1 | sed 's/^ext=//')
CUR_EXT=$(echo "$LAST_EXT2" | tail -1 | sed 's/^ext=//')
if [ -n "$PREV_EXT" ] && [ -n "$CUR_EXT" ] && [ "$PREV_EXT" != "$CUR_EXT" ]; then
  CHANGED=$(python3 - "$PREV_EXT" "$CUR_EXT" <<'PYEOF'
import sys
prev = dict(kv.split(':', 1) for kv in sys.argv[1].split(',') if ':' in kv)
cur = dict(kv.split(':', 1) for kv in sys.argv[2].split(',') if ':' in kv)
recovered = [k for k in cur if cur.get(k) == 'OK' and prev.get(k) == 'FAIL']
lost = [k for k in cur if cur.get(k) == 'FAIL' and prev.get(k) == 'OK']
print('RECOVERED:' + ','.join(recovered) if recovered else '', 'LOST:' + ','.join(lost) if lost else '')
PYEOF
)
  RECOVERED_PART=$(echo "$CHANGED" | grep -o 'RECOVERED:[^ ]*' | cut -d: -f2)
  LOST_PART=$(echo "$CHANGED" | grep -o 'LOST:[^ ]*' | cut -d: -f2)
  if [ -n "$RECOVERED_PART" ]; then
    echo "  外部源恢复: $RECOVERED_PART（上次 FAIL → 本次 OK——可执行顺延真机任务）"
  fi
  if [ -n "$LOST_PART" ]; then
    echo "  外部源中断: $LOST_PART（上次 OK → 本次 FAIL——外部依赖不可用，相关任务可能失败）"
  fi
fi

# 5) 判定
if [ "$STREAK" -ge 3 ]; then
  echo "HISTORY_TREND_FAIL（连续 $STREAK 次巡检失败——需要人工介入）"
  exit 1
fi
echo "HISTORY_TREND_OK（最近判定 $(tail -1 "$HISTORY" | awk '{print $2}')）"
exit 0
