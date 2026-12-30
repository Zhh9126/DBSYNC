#!/bin/bash
# perf_baseline.sh——迁移性能基线（Wave168）
# 用途：标准场景（Kingbase 1 万行→MySQL）跑 N 轮迁移记录耗时/吞吐/分片统计，
#       中位数写入 /datasync/run-wave32/logs/perf_baseline.log（追加式历史——性能回归可对比）。
# 用法：bash tools/perf_baseline.sh [行数=10000] [轮数=3] [--keep 保留场景资产]
set -uo pipefail

ROWS="${1:-10000}"
ROUNDS="${2:-3}"
KEEP=0
for a in "$@"; do [ "$a" = "--keep" ] && KEEP=1; done

BASE_URL="${BASE_URL:-http://127.0.0.1:18686}"
PERF_LOG=/datasync/run-wave32/logs/perf_baseline.log
TS=$(date '+%Y-%m-%d %H:%M:%S')
SRC_TABLE="w_perf_t"
TGT_DB="w_perfdb"
TAG="[perf] "

echo "$TAG 行数=$ROWS 轮数=$ROUNDS"

# 0) 服务就绪
code=000
for i in 1 2 3 4 5 6; do
  code=$(curl -s -o /dev/null -w "%{http_code}" --max-time 3 "$BASE_URL/login.html")
  [ "$code" = "200" ] && break
  sleep 5
done
if [ "$code" != "200" ]; then
  echo "$TAG FAIL: 服务不可达（$code）"
  exit 1
fi
CK=$(mktemp)
curl -s -c "$CK" -o /dev/null -d "username=admin&password=admin" "$BASE_URL/login"

# 1) 场景准备（凭据取自既有连接器）
KBPW=$(curl -s -b "$CK" "$BASE_URL/connector/get?id=1570390717317124096" | python3 -c "import sys,json; print(((json.load(sys.stdin).get('data') or {}).get('config') or {}).get('password',''))")
MYPW=$(curl -s -b "$CK" "$BASE_URL/connector/get?id=1570390158325452800" | python3 -c "import sys,json; print(((json.load(sys.stdin).get('data') or {}).get('config') or {}).get('password',''))")
if [ -z "$KBPW" ] || [ -z "$MYPW" ]; then
  echo "$TAG FAIL: 凭据获取失败"
  rm -f "$CK"
  exit 1
fi

SJ=""
MCJ=/root/.m2/repository/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar
PGJ=$(find /root/.m2/repository -name "postgresql-42.7.5.jar" | head -1)
JAVA_DIR=$(mktemp -d)
JAVA_SRC="$JAVA_DIR/PerfSetup.java"
cat > "$JAVA_SRC" <<'EOF'
import java.sql.*;
public class PerfSetup {
    public static void main(String[] a) throws Exception {
        int rows = Integer.parseInt(a[2]);
        Connection s = DriverManager.getConnection("jdbc:postgresql://192.168.220.170:54321/TEST", "system", a[0]);
        Statement st = s.createStatement();
        st.execute("DROP TABLE IF EXISTS public.w_perf_t");
        st.execute("CREATE TABLE public.w_perf_t (id INTEGER PRIMARY KEY, val INTEGER, note TEXT)");
        PreparedStatement ps = s.prepareStatement("INSERT INTO public.w_perf_t(id, val, note) VALUES (?,?,?)");
        for (int i = 1; i <= rows; i++) {
            ps.setInt(1, i); ps.setInt(2, i % 97); ps.setString(3, "基线" + (i % 11));
            ps.addBatch();
            if (i % 500 == 0) ps.executeBatch();
        }
        ps.executeBatch();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM public.w_perf_t");
        rs.next();
        System.out.println("SRC_ROWS=" + rs.getInt(1));
        s.close();
        Connection t = DriverManager.getConnection("jdbc:mysql://192.168.220.170:3306/?useSSL=false", "root", a[1]);
        t.createStatement().execute("DROP DATABASE IF EXISTS w_perfdb");
        t.createStatement().execute("CREATE DATABASE w_perfdb CHARACTER SET utf8mb4");
        t.close();
        System.out.println("TGT_READY");
    }
}
EOF
javac -cp "$PGJ:$MCJ" -d "$JAVA_DIR" "$JAVA_SRC"
java -cp "$JAVA_DIR:$PGJ:$MCJ" PerfSetup "$KBPW" "$MYPW" "$ROWS"
rm -rf "$JAVA_DIR"
[ $? -ne 0 ] && echo "$TAG FAIL: 场景准备失败" && rm -f "$CK" && exit 1

# 2) 连接器
SID=$(curl -s -b "$CK" -X POST --data-urlencode "name=GS-PERF-Src" --data-urlencode "connectorType=GaussDB" \
  --data-urlencode "host=192.168.220.170" --data-urlencode "port=54321" --data-urlencode "database=TEST" \
  --data-urlencode "username=system" --data-urlencode "password=$KBPW" \
  --data-urlencode "isSource=1" --data-urlencode "isTarget=1" "$BASE_URL/connector/add" | python3 -c "import sys,json; print(json.load(sys.stdin).get('data'))")
MYID=$(curl -s -b "$CK" -X POST --data-urlencode "name=MY-PERF-Tgt" --data-urlencode "connectorType=MySQL" \
  --data-urlencode "host=192.168.220.170" --data-urlencode "port=3306" --data-urlencode "database=$TGT_DB" \
  --data-urlencode "username=root" --data-urlencode "password=$MYPW" \
  --data-urlencode "isSource=1" --data-urlencode "isTarget=1" "$BASE_URL/connector/add" | python3 -c "import sys,json; print(json.load(sys.stdin).get('data'))")
sleep 25

DM='[{"index":0,"sourceConnectorId":"'$SID'","targetConnectorId":"'$MYID'","sourceDatabase":"TEST","sourceSchema":"public","targetDatabase":"'$TGT_DB'","targetSchema":"","tableMappings":[{"index":0,"sourceTable":"'$SRC_TABLE'","targetTable":"W_PERF_T"}]}]'

# 3) N 轮基准
DURATIONS=()
for r in $(seq 1 "$ROUNDS"); do
  # 目标表重建（等价全新迁移）
  RESET_DIR=$(mktemp -d)
  cat > "$RESET_DIR/PerfReset.java" <<'EOF'
import java.sql.*;
public class PerfReset {
    public static void main(String[] a) throws Exception {
        Connection t = DriverManager.getConnection("jdbc:mysql://192.168.220.170:3306/w_perfdb?useSSL=false", "root", a[0]);
        Statement st = t.createStatement();
        try { st.execute("DROP TABLE W_PERF_T"); } catch (Exception ignore) {}
        t.close();
    }
}
EOF
  javac -cp "$MCJ" -d "$RESET_DIR" "$RESET_DIR/PerfReset.java"
  java -cp "$RESET_DIR:$MCJ" PerfReset "$MYPW"
  rm -rf "$RESET_DIR"

  TASK=$(curl -s -b "$CK" -X POST --data-urlencode "name=PERF-BASE-$r" --data-urlencode "databaseMappingsJson=$DM" \
    --data-urlencode "enableCopySchema=1" --data-urlencode "enableCopyData=1" "$BASE_URL/database-sync/add" | python3 -c "import sys,json; print(json.load(sys.stdin).get('data'))")
  [ -z "$TASK" ] && echo "$TAG 第 $r 轮任务创建失败" && continue
  START_MS=$(date +%s%3N)
  curl -s -b "$CK" -X POST -d "id=$TASK" "$BASE_URL/database-sync/start" > /dev/null
  # 轮询完成（pct=100 或超时 300s）
  DONE=0
  for w in $(seq 1 300); do
    PCT=$(curl -s -b "$CK" -X POST -d "taskId=$TASK" "$BASE_URL/database-sync/taskProgress" | python3 -c "import sys,json; print((json.load(sys.stdin).get('data') or {}).get('percentSlices', 0))" 2>/dev/null)
    if [ "${PCT:-0}" = "100" ]; then
      # Wave168：PCT=100 后等待数据可见（连接压力下分片写入有延迟——默认 3 秒）
      sleep 3
      DONE=1 && break
    fi
    sleep 1
  done
  END_MS=$(date +%s%3N)
  DUR=$(( END_MS - START_MS ))
  if [ "$DONE" = "1" ]; then
    TGT_ROWS=$(curl -s -b "$CK" -X POST --data-urlencode "sourceConnectorId=$SID" --data-urlencode "sourceDatabase=TEST" --data-urlencode "sourceSchema=public" --data-urlencode "targetConnectorId=$MYID" --data-urlencode "targetDatabase=$TGT_DB" --data-urlencode "tablePairs=$SRC_TABLE|W_PERF_T" --data-urlencode "columns=id" "$BASE_URL/database-sync/columnProfile" | python3 -c "
import sys, json
rows = json.load(sys.stdin).get('data') or []
print((rows[0].get('target') or {}).get('cnt', 0) if rows else 0)" 2>/dev/null)
    THROUGHPUT=$(python3 -c "print(int($TGT_ROWS * 1000 / $DUR)) if $DUR > 0 else print(0)")
    echo "$TAG 第 $r 轮: ${DUR}ms 行数=$TGT_ROWS 吞吐=${THROUGHPUT}行/秒"
    DURATIONS+=("$DUR")
  else
    echo "$TAG 第 $r 轮: 超时未完成"
  fi
  curl -s -b "$CK" -X POST -d "id=$TASK" "$BASE_URL/database-sync/remove" > /dev/null
done

# 4) 中位数汇总 + 落盘
if [ ${#DURATIONS[@]} -gt 0 ]; then
  MEDIAN=$(printf '%s\n' "${DURATIONS[@]}" | sort -n | awk '{a[NR]=$1} END {print NR % 2 ? a[(NR+1)/2] : int((a[NR/2]+a[NR/2+1])/2)}')
  BEST=$(printf '%s\n' "${DURATIONS[@]}" | sort -n | head -1)
  WORST=$(printf '%s\n' "${DURATIONS[@]}" | sort -n | tail -1)
  MED_TP=$(python3 -c "print(int($ROWS * 1000 / $MEDIAN)) if $MEDIAN > 0 else print(0)")
  LINE="$TS rows=$ROWS rounds=$ROUNDS median=${MEDIAN}ms best=${BEST}ms worst=${WORST}ms throughput=${MED_TP}rows/s"
  mkdir -p "$(dirname "$PERF_LOG")"
  echo "$LINE" >> "$PERF_LOG"
  echo "$TAG 基线（中位）: ${MEDIAN}ms / ${ROWS} 行 = ${MED_TP} 行/秒"
  echo "$TAG 已记录 $PERF_LOG"
  echo "$TAG 历史: $(grep -c . "$PERF_LOG") 条"
fi

# 5) 清理
if [ "$KEEP" != "1" ]; then
  curl -s -b "$CK" -X POST -d "id=$SID" "$BASE_URL/connector/remove" > /dev/null
  curl -s -b "$CK" -X POST -d "id=$MYID" "$BASE_URL/connector/remove" > /dev/null
  CLEAN_DIR=$(mktemp -d)
  cat > "$CLEAN_DIR/PerfClean.java" <<'EOF'
import java.sql.*;
public class PerfClean {
    public static void main(String[] a) throws Exception {
        try (Connection t = DriverManager.getConnection("jdbc:mysql://192.168.220.170:3306/?useSSL=false", "root", a[0])) {
            t.createStatement().execute("DROP DATABASE IF EXISTS w_perfdb");
        }
        try (Connection s = DriverManager.getConnection("jdbc:postgresql://192.168.220.170:54321/TEST", "system", a[1])) {
            s.createStatement().execute("DROP TABLE IF EXISTS public.w_perf_t");
        }
        System.out.println("CLEAN_DONE");
    }
}
EOF
  javac -cp "$PGJ:$MCJ" -d "$CLEAN_DIR" "$CLEAN_DIR/PerfClean.java"
  java -cp "$CLEAN_DIR:$PGJ:$MCJ" PerfClean "$MYPW" "$KBPW"
  rm -rf "$CLEAN_DIR"
fi
rm -f "$CK"
echo "$TAG 完成"
