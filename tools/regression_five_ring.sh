#!/bin/bash
# 五环链路整体回归脚本（Wave131 沉淀——对比→建议→创建→启动→结果回流）
# 用法：bash tools/regression_five_ring.sh [--keep]
# 说明：SQLite 双侧造场景（双绿/行数差异）→ 校验建议 → 一键创建（health+full+autoStart）
#       → taskSummary 轮询至完成 → 五环断言 → 清理（--keep 保留资产）
set -u
BASE_URL="http://127.0.0.1:18686"
CK=$(mktemp /tmp/five_ring_ck.XXXXXX)
SJ=$(find /root/.m2/repository -name "sqlite-jdbc-*.jar" | head -1)
H2JAR=/root/.m2/repository/com/h2database/h2/2.2.224/h2-2.2.224.jar
KEEP="${1:-}"
PASS=0; FAIL=0
ok()   { PASS=$((PASS+1)); echo "  [OK] $1"; }
bad()  { FAIL=$((FAIL+1)); echo "  [FAIL] $1"; }
check(){ [ "$1" = "$2" ] && ok "$3 (=$1)" || bad "$3 期望=$2 实际=$1"; }

echo "== 五环链路回归 =="
# 服务健康
code=$(curl -s -o /dev/null -w "%{http_code}" --max-time 5 $BASE_URL/login.html)
[ "$code" = "200" ] && ok "服务健康" || { bad "服务不可达($code)"; exit 1; }
curl -s -c "$CK" -o /dev/null -d "username=admin&password=admin" $BASE_URL/login

# 场景（src: t1=10 双绿 t3=9；tgt: T1=10 T3=6 行数差异）
SRC=$(mktemp /tmp/fr_src.XXXXXX.db); TGT=$(mktemp /tmp/fr_tgt.XXXXXX.db)
cat > /tmp/FRSeed.java <<EOF
import java.sql.*;
public class FRSeed {
    public static void main(String[] a) throws Exception {
        Connection s = DriverManager.getConnection("jdbc:sqlite:$SRC", "", "");
        s.createStatement().execute("CREATE TABLE t1 (id INTEGER PRIMARY KEY, name TEXT)");
        s.createStatement().execute("CREATE TABLE t3 (id INTEGER PRIMARY KEY, name TEXT)");
        PreparedStatement ps = s.prepareStatement("INSERT INTO t1(id) VALUES (?)");
        for (int i = 1; i <= 10; i++) { ps.setInt(1, i); ps.executeUpdate(); }
        ps = s.prepareStatement("INSERT INTO t3(id) VALUES (?)");
        for (int i = 1; i <= 9; i++) { ps.setInt(1, i); ps.executeUpdate(); }
        s.close();
        Connection t = DriverManager.getConnection("jdbc:sqlite:$TGT", "", "");
        t.createStatement().execute("CREATE TABLE T1 (id INTEGER PRIMARY KEY, name TEXT)");
        t.createStatement().execute("CREATE TABLE T3 (id INTEGER PRIMARY KEY, name TEXT)");
        PreparedStatement pt = t.prepareStatement("INSERT INTO T1(id) VALUES (?)");
        for (int i = 1; i <= 10; i++) { pt.setInt(1, i); pt.executeUpdate(); }
        pt = t.prepareStatement("INSERT INTO T3(id) VALUES (?)");
        for (int i = 1; i <= 6; i++) { pt.setInt(1, i); pt.executeUpdate(); }
        t.close();
    }
}
EOF
javac -cp $SJ /tmp/FRSeed.java && java -cp /tmp:$SJ FRSeed && ok "场景就绪（t1 10/10 双绿、t3 9/6 差异）"

SID=$(curl -s -b "$CK" -X POST --data-urlencode "name=FR-Src-$$" --data-urlencode "connectorType=SQLite" \
  --data-urlencode "serviceName=$SRC" --data-urlencode "host=127.0.0.1" --data-urlencode "port=18686" \
  --data-urlencode "username=" --data-urlencode "password=" \
  --data-urlencode "isSource=1" --data-urlencode "isTarget=1" $BASE_URL/connector/add | python3 -c "import sys,json; print(json.load(sys.stdin).get('data'))")
TID_C=$(curl -s -b "$CK" -X POST --data-urlencode "name=FR-Tgt-$$" --data-urlencode "connectorType=SQLite" \
  --data-urlencode "serviceName=$TGT" --data-urlencode "host=127.0.0.1" --data-urlencode "port=18686" \
  --data-urlencode "username=" --data-urlencode "password=" \
  --data-urlencode "isSource=1" --data-urlencode "isTarget=1" $BASE_URL/connector/add | python3 -c "import sys,json; print(json.load(sys.stdin).get('data'))")
sleep 25

echo "== 环1: 联合检查（差异发现） =="
UNI=$(curl -s -b "$CK" -X POST --data-urlencode "sourceConnectorId=$SID" --data-urlencode "targetConnectorId=$TID_C" \
  --data-urlencode "tablePairs=t1|T1
t3|T3" $BASE_URL/database-sync/unifiedCompare | python3 -c "
import sys, json
d = json.load(sys.stdin).get('data') or {}
print('%s %s %s' % (d.get('structureDiffCount'), d.get('rowsMismatchCount'), d.get('bothOkCount')))
")
check "$UNI" "0 1 1" "联合检查汇总（结构差/行数差/双绿）"

echo "== 环2: 校验建议（模式推荐） =="
SG=$(curl -s -b "$CK" -X POST --data-urlencode "sourceConnectorId=$SID" --data-urlencode "targetConnectorId=$TID_C" \
  --data-urlencode "tablePairs=t1|T1
t3|T3" $BASE_URL/database-sync/validateSuggest | python3 -c "
import sys, json
modes = [it.get('mode') for it in (json.load(sys.stdin).get('data') or [])]
print(' '.join(modes))
")
check "$SG" "health full" "建议模式（t1=health t3=full）"

echo "== 环3+4: 一键创建+启动（full: t3） =="
TASK=$(curl -s -b "$CK" -X POST --data-urlencode "sourceConnectorId=$SID" --data-urlencode "targetConnectorId=$TID_C" \
  --data-urlencode "compareMode=full" --data-urlencode "tablePairs=t3|T3" \
  --data-urlencode "autoStart=1" --data-urlencode "name=FR回归-full" \
  $BASE_URL/validate-sync/createFromSuggest | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('data') or '')")
[ -n "$TASK" ] && [ "$TASK" != "None" ] && ok "任务创建（$TASK）" || bad "任务创建失败"

echo "== 环5: 结果回流（轮询至完成） =="
SUM="3 9 3"  # 期望 state=3 total=9(t3 源行数) diff=3(9-6)
GOT=""
for i in $(seq 1 15); do
  sleep 2
  GOT=$(curl -s -b "$CK" -X POST -d "taskId=$TASK" $BASE_URL/validate-sync/taskSummary | python3 -c "
import sys, json
s = json.load(sys.stdin).get('data') or {}
print('%s %s %s' % (s.get('state'), s.get('total'), s.get('diff')))
" 2>/dev/null)
  [ "$GOT" = "$SUM" ] && break
done
check "$GOT" "$SUM" "执行摘要（state/total/diff）"

echo "== 清理 =="
[ -z "$KEEP" ] && {
  [ -n "$TASK" ] && curl -s -b "$CK" -X POST -d "id=$TASK" $BASE_URL/validate-sync/remove > /dev/null
  curl -s -b "$CK" -X POST -d "id=$SID" $BASE_URL/connector/remove > /dev/null
  curl -s -b "$CK" -X POST -d "id=$TID_C" $BASE_URL/connector/remove > /dev/null
  rm -f "$SRC" "$TGT" /tmp/FRSeed.java /tmp/FRSeed.class "$CK"
  ok "资产已清理"
} || echo "  (--keep 保留资产)"

echo "== 结果: PASS=$PASS FAIL=$FAIL =="
[ $FAIL -eq 0 ] && echo "FIVE_RING_ALL_PASS" || echo "FIVE_RING_HAS_FAILURE"
exit $FAIL
