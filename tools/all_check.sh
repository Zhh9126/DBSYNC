#!/bin/bash
# 一键三重巡检（Wave135 合流——站点巡检 + 五环链路回归 + 文档门禁）
# 用法：bash tools/all_check.sh [--quick 站点巡检跳过 js / --keep 五环保留资产]
# 判定：三段全过输出 ALL_CHECK_PASS，任一失败输出 ALL_CHECK_FAILURE（退出码=累计失败数）
set -u
ROOT="/datasync/DBSYNC"
cd "$ROOT"
QUICK=""; KEEP=""
for a in "$@"; do
  case "$a" in
    --quick) QUICK="--quick" ;;
    --keep)  KEEP="--keep" ;;
  esac
done
TOTAL_FAIL=0

echo "######## 1/3 站点巡检 ########"
bash tools/site_inspect.sh $QUICK
RC=$?
[ $RC -gt 0 ] && echo "  >> 站点巡检失败（$RC）"
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 2/3 五环链路回归 ########"
bash tools/regression_five_ring.sh $KEEP
RC=$?
[ $RC -gt 0 ] && echo "  >> 五环回归失败（$RC）"
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 3/3 文档门禁 ########"
python3 tools/check_manual_sync.py > /tmp/all_check_gate.txt 2>&1
RC=$?
grep -E "通过|OK" /tmp/all_check_gate.txt | tail -2
[ $RC -gt 0 ] && echo "  >> 文档门禁失败（$RC）"
rm -f /tmp/all_check_gate.txt
TOTAL_FAIL=$((TOTAL_FAIL + RC))

echo ""
echo "######## 汇总: 累计失败 $TOTAL_FAIL ########"
[ $TOTAL_FAIL -eq 0 ] && echo "ALL_CHECK_PASS" || echo "ALL_CHECK_FAILURE"
exit $TOTAL_FAIL
