#!/bin/bash
# 文档双索引交叉校验（Wave139 修正版——基于实际编号规律）
# 校验三项：
#   1) README 摘要章映射：章号 = Wave + 16（Wave35 起每 Wave 一章）+ Wave 单调递增
#   2) README 与 DEVELOPMENT_PLAN 的 Wave 覆盖一致性（README 集合 ⊆ PLAN 集合，允许落后最新 1-2 个 Wave）
#   3) DEVELOPMENT_PLAN 交付节 Wave 单调递增 + 双索引第 0 节存在
# 用法：bash tools/check_doc_index.sh → DOC_INDEX_PASS / DOC_INDEX_FAILURE（退出码=失败数）
set -u
ROOT="/datasync/DBSYNC"
cd "$ROOT"
PASS=0; FAIL=0
ok()  { PASS=$((PASS+1)); }
bad() { FAIL=$((FAIL+1)); echo "  [FAIL] $1"; }

echo "== 文档双索引交叉校验 =="

# 1) README 摘要章映射（章号=Wave+16）
RMAP=$(grep -oE "^## [0-9]+\. Wave[0-9]+" README.md | sed "s/## //;s/\. Wave/ /" | sort -n -k1)
RCOUNT=$(echo "$RMAP" | grep -c .)
echo "  README 摘要章扫描: $RCOUNT 个"
MAPBAD=0; PREVW=0
while read -r ch w; do
  [ -z "$w" ] && continue
  exp=$((w + 16))
  if [ "$ch" != "$exp" ]; then bad "README 第 $ch 章 Wave$w（期望章号 $exp——章号应=Wave+16）"; MAPBAD=$((MAPBAD+1)); fi
  if [ "$w" -le "$PREVW" ]; then bad "README Wave$w 未单调递增（前值 $PREVW）"; MAPBAD=$((MAPBAD+1)); fi
  PREVW=$w
done <<EOF
$RMAP
EOF
[ $MAPBAD -eq 0 ] && { ok; echo "  章号映射（Wave+16）与单调性: 通过（Wave35-$PREVW）"; }

# 2) Wave 覆盖一致性：README Wave 集合 ⊆ PLAN Wave 集合（允许差最新 1-2 个）
RW=$(echo "$RMAP" | awk "{print \$2}" | sort -n)
PW=$(grep -oE "^## [0-9]+\. Wave[0-9]+ 交付" docs/DEVELOPMENT_PLAN.md | grep -oE "Wave[0-9]+" | sed "s/Wave//" | sort -n)
PCOUNT=$(echo "$PW" | grep -c .)
echo "  DEVELOPMENT_PLAN 交付节扫描: $PCOUNT 个"
DIFFW=$(comm -23 <(echo "$RW") <(echo "$PW") | grep -c .)
MISSING=$(comm -23 <(echo "$PW") <(echo "$RW") | grep -c .)
if [ $MISSING -gt 2 ]; then bad "PLAN 交付节缺 Wave $MISSING 个（README 有而 PLAN 无——超容忍 2）"; else ok; fi
if [ $DIFFW -gt 0 ]; then bad "README 摘要章有 $DIFFW 个 Wave 不在 PLAN 交付节中"; else ok; fi
echo "  Wave 覆盖: README 落后 PLAN 差 $MISSING 个（容忍 ≤2）"

# 3) PLAN 交付节 Wave 单调 + 索引存在
PPREV=0; PBAD=0
for w in $PW; do
  [ "$w" -le "$PPREV" ] && { bad "PLAN Wave$w 未单调（前 $PPREV）"; PBAD=$((PBAD+1)); }
  PPREV=$w
done
[ $PBAD -eq 0 ] && { ok; echo "  PLAN Wave 单调性: 通过（到 Wave$PPREV）"; }
grep -q "交付摘要章索引" README.md && ok || bad "README 第 0 节索引缺失"
grep -q "能力域交付索引" docs/DEVELOPMENT_PLAN.md && ok || bad "DEVELOPMENT_PLAN 第 0 节索引缺失"
grep -q "摘要章号 = Wave 号 + 16" README.md && ok || bad "README 索引对照规则说明缺失"

echo "== 结果: PASS=$PASS FAIL=$FAIL =="
[ $FAIL -eq 0 ] && echo "DOC_INDEX_PASS" || echo "DOC_INDEX_FAILURE"
exit $FAIL
