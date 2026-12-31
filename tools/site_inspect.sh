#!/bin/bash
# 站点巡检脚本（Wave132 沉淀——curl 级全站页面可达性 + 全部 js 语法平衡 + 手册渲染）
# 用法：bash tools/site_inspect.sh [ --quick 只查页面不扫 js ]
# 输出：SITE_INSPECT_ALL_PASS / SITE_INSPECT_HAS_FAILURE（退出码=失败数）
set -u
BASE_URL="http://127.0.0.1:18686"
ROOT="/datasync/DBSYNC"
CK=$(mktemp /tmp/site_ck.XXXXXX)
QUICK="${1:-}"
PASS=0; FAIL=0
ok()  { PASS=$((PASS+1)); }
bad() { FAIL=$((FAIL+1)); echo "  [FAIL] $1"; }

echo "== 站点巡检 =="
# 服务健康 + 登录
code=$(curl -s -o /dev/null -w "%{http_code}" --max-time 5 $BASE_URL/login.html)
[ "$code" = "200" ] && ok || { echo "服务不可达($code)"; exit 1; }
curl -s -c "$CK" -o /dev/null -d "username=admin&password=admin" $BASE_URL/login
ok

# 1) 全站页面可达性（sidebar 菜单 URL + login + manual）
URLS=$(grep -o 'url="[^"]*"' $ROOT/dbdatasync-web/src/main/resources/public/sidebar.html | sed 's/url="//;s/"//' | sort -u)
COUNT=0
for u in $URLS; do
  COUNT=$((COUNT+1))
  c=$(curl -s -b "$CK" -o /dev/null -w "%{http_code}" --max-time 8 "$BASE_URL$u")
  [ "$c" = "200" ] && ok || bad "页面 $u -> $c"
done
# 附加核心页
for u in /login.html /manual; do
  COUNT=$((COUNT+1))
  c=$(curl -s -b "$CK" -o /dev/null -w "%{http_code}" --max-time 8 "$BASE_URL$u")
  [ "$c" = "200" ] && ok || bad "核心页 $u -> $c"
done
echo "  页面巡检: $COUNT 个（含菜单 $((COUNT-2)) + 核心 2）"

# 1.5) 关键页面内容断言（Wave147——页面 200 之上验证内容正确性：
#      核心页含预期关键字——防「页面 200 但内容空白/错页」）
KEYCHECKS=0; KEYFAIL=0
check_page_content() {
  local url="$1"; local keyword="$2"
  KEYCHECKS=$((KEYCHECKS+1))
  local body
  body=$(curl -s -b "$CK" --max-time 8 "$BASE_URL$url")
  if echo "$body" | grep -q "$keyword"; then
    ok
  else
    KEYFAIL=$((KEYFAIL+1))
    bad "内容断言 $url 不含关键字「$keyword」（页面 200 但内容异常）"
  fi
}
check_page_content "/index" "运行总览"
check_page_content "/connector/list" "连接管理"
check_page_content "/mapping/list" "驱动列表"
check_page_content "/validate-sync/list" "对比任务列表"
check_page_content "/audit-log/list" "操作审计"
check_page_content "/manual" "文档基线"
# Wave149 扩展：4 个功能域核心页（数据追踪/单点登录/AI 配置/数据归档）
check_page_content "/data-tracking/index" "数据追踪"
check_page_content "/sso-config/index" "单点登录"
check_page_content "/llm-config/index" "AI 配置"
# Wave181：功能词级断言——近期新功能按钮渲染防退化（按钮丢失时页面仍 200 但功能不可用）
check_page_content "/llm-config/index" "轻量探测"
check_page_content "/data-archive/index" "数据归档"
echo "  内容断言: $KEYCHECKS 个核心页关键字（失败 $KEYFAIL）"

# 1.7) 运行时健康（Wave153——actuator /actuator/health 组件级断言：
#      整体状态 + diskSpace 磁盘满护栏 + ping——防「页面 200 但运行时已劣化」）
HJSON=$(curl -s -b "$CK" --max-time 8 "$BASE_URL/actuator/health" 2>/dev/null)
HC=$(curl -s -b "$CK" -o /dev/null -w "%{http_code}" --max-time 8 "$BASE_URL/actuator/health")
HSTATUS=$(echo "$HJSON" | python3 -c "import sys,json; print(json.load(sys.stdin).get('status',''))" 2>/dev/null)
HDISK=$(echo "$HJSON" | python3 -c "import sys,json; print(((json.load(sys.stdin).get('components') or {}).get('diskSpace') or {}).get('status',''))" 2>/dev/null)
HFREE=$(echo "$HJSON" | python3 -c "import sys,json; d=(((json.load(sys.stdin).get('components') or {}).get('diskSpace') or {}).get('details') or {}); print(d.get('free',0))" 2>/dev/null)
HPING=$(echo "$HJSON" | python3 -c "import sys,json; print(((json.load(sys.stdin).get('components') or {}).get('ping') or {}).get('status',''))" 2>/dev/null)
[ "$HC" = "200" ] && ok || bad "运行时健康端点不可达 ($HC)"
[ "$HSTATUS" = "UP" ] && ok || bad "运行时整体状态非 UP（$HSTATUS）"
[ "$HDISK" = "UP" ] && ok || bad "diskSpace 组件非 UP（磁盘越过阈值）"
[ "$HPING" = "UP" ] && ok || bad "ping 组件非 UP"
echo "  运行时健康: status=$HSTATUS diskSpace=$HDISK(p free=$((HFREE/1024/1024))MB) ping=$HPING"

# 1.8) JVM 指标（Wave167——actuator /actuator/metrics 定量断言：
#      heap 使用率与系统 CPU——运行时健康从「状态」升级「指标」，防 OOM/饱和前兆）
metric_value() {
  curl -s -b "$CK" --max-time 5 "$BASE_URL/actuator/metrics/$1" 2>/dev/null \
    | python3 -c "import sys,json; m=json.load(sys.stdin).get('measurements') or []; print(m[0].get('value') if m else '')" 2>/dev/null
}
JVMHUSED=$(metric_value "jvm.memory.used?tag=area:heap")
JVMHMAX=$(metric_value "jvm.memory.max?tag=area:heap")
JVMCPU=$(metric_value "system.cpu.usage")
if [ -n "$JVMHUSED" ] && [ -n "$JVMHMAX" ] && [ -n "$JVMCPU" ]; then
  JVMHPCT=$(python3 -c "print(int(round(100.0 * $JVMHUSED / $JVMHMAX)) if $JVMHMAX > 0 else 0)" 2>/dev/null)
  JVMCPUPCT=$(python3 -c "print(int(round(100.0 * $JVMCPU)) if $JVMCPU >= 0 else -1)" 2>/dev/null)
  [ "${JVMHPCT:-0}" -lt 95 ] && ok || bad "JVM 堆使用率 ${JVMHPCT}% 越过 95%（OOM 前兆）"
  [ "${JVMCPUPCT:-0}" -lt 95 ] && ok || bad "系统 CPU 使用率 ${JVMCPUPCT}% 越过 95%（饱和）"
  [ -n "$JVMHPCT" ] && ok || bad "JVM 指标解析异常"
  JVMHUMB=$(python3 -c "print(int($JVMHUSED/1024/1024))" 2>/dev/null)
  JVMHMAMB=$(python3 -c "print(int($JVMHMAX/1024/1024))" 2>/dev/null)
  echo "  JVM 指标: heap=${JVMHUMB}MB/${JVMHMAMB}MB（${JVMHPCT}%） cpu=${JVMCPUPCT}%"
  # Wave177：GC 暂停指标（jvm.gc.pause——单次 STW 与平均暂停，性能劣化前兆与 heap 互补）
  GCJSON=$(curl -s -b "$CK" --max-time 5 "$BASE_URL/actuator/metrics/jvm.gc.pause" 2>/dev/null)
  GCCOUNT=$(echo "$GCJSON" | python3 -c "import sys,json; m={x.get('statistic'):x.get('value') for x in (json.load(sys.stdin).get('measurements') or [])}; print(int(m.get('COUNT') or 0))" 2>/dev/null)
  GCTOTAL=$(echo "$GCJSON" | python3 -c "import sys,json; m={x.get('statistic'):x.get('value') for x in (json.load(sys.stdin).get('measurements') or [])}; print(m.get('TOTAL_TIME') or 0)" 2>/dev/null)
  GCMAX=$(echo "$GCJSON" | python3 -c "import sys,json; m={x.get('statistic'):x.get('value') for x in (json.load(sys.stdin).get('measurements') or [])}; print(m.get('MAX') or 0)" 2>/dev/null)
  if [ -n "$GCCOUNT" ] && [ "$GCCOUNT" -gt 0 ]; then
    GCAVGMS=$(python3 -c "print(int(round(1000.0 * $GCTOTAL / $GCCOUNT)))" 2>/dev/null)
    GCMAXMS=$(python3 -c "print(int(round(1000.0 * $GCMAX)) if $GCMAX > 0 else 0)" 2>/dev/null)
    [ "${GCMAXMS:-0}" -lt 1000 ] && ok || bad "GC 单次暂停 ${GCMAXMS}ms 超过 1 秒（STW 异常）"
    [ "${GCAVGMS:-0}" -lt 100 ] && ok || bad "GC 平均暂停 ${GCAVGMS}ms 超过 100ms（GC 压力大）"
    echo "  GC 指标: ${GCCOUNT} 次 / 累计 ${GCTOTAL}s（平均 ${GCAVGMS}ms / 最大 ${GCMAXMS}ms）"
  else
    echo "  GC 指标: 采集失败或尚无 GC 发生"
  fi
else
  bad "JVM 指标端点不可达（/actuator/metrics）"
  echo "  JVM 指标: 采集失败"
fi

# 2) 全部 js 语法平衡（基线快照对比模式——简化检查器不识别正则字面量/模板字符串，
#    历史文件普遍存在固有差值；巡检语义为「检出增量语法风险」：与基线快照 diff，
#    任何差值漂移（新改动引入）都会被检出。--init-baseline 重建快照。）
if [ "$QUICK" != "--quick" ]; then
  BASELINE=$ROOT/tools/.js-syntax-baseline.txt
  INIT=""
  [ "${2:-}" = "--init-baseline" ] || [ "$QUICK" = "--init-baseline" ] && INIT=1
  CUR=$(mktemp /tmp/js_cur.XXXXXX)
  JSCOUNT=0
  for f in $(find $ROOT/dbdatasync-web/src/main/resources/static/js -name "*.js" | sort); do
    JSCOUNT=$((JSCOUNT+1))
    OUT=$(python3 - "$f" <<'PYEOF'
import sys
src = open(sys.argv[1], encoding='utf-8').read()
def strip_js(s):
    out=[]; i=0; n=len(s)
    while i<n:
        c=s[i]
        if c=='/' and i+1<n and s[i+1]=='/':
            j=s.find('\n',i); i=n if j<0 else j
        elif c=='/' and i+1<n and s[i+1]=='*':
            j=s.find('*/',i+2); i=n if j<0 else j+2
        elif c=='"' or c=="'" or c=='`':
            q=c; i+=1
            while i<n:
                if s[i]=='\\': i+=2; continue
                if s[i]==q: break
                if q in '"`' and s[i]=='\n': break
                i+=1
            i+=1
        else:
            out.append(c); i+=1
    return ''.join(out)
core = strip_js(src)
print("%d %d %d" % (core.count('{')-core.count('}'), core.count('(')-core.count(')'), core.count('[')-core.count(']')))
PYEOF
)
    echo "$(basename $f):$OUT" >> "$CUR"
  done
  if [ -n "$INIT" ] || [ ! -f "$BASELINE" ]; then
    cp "$CUR" "$BASELINE"
    echo "  js 语法基线已建立/重建: $JSCOUNT 个文件 -> $BASELINE"
    ok
  else
    DIFF=$(diff "$BASELINE" "$CUR" | grep '^<' | wc -l)
    NEWF=$(diff "$BASELINE" "$CUR" | grep '^>' | wc -l)
    if [ $DIFF -eq 0 ] && [ $NEWF -eq 0 ]; then
      ok
    else
      diff "$BASELINE" "$CUR" | grep '^[<>]' | head -10 | sed 's/^/    /'
      bad "js 语法基线漂移（变更 $DIFF 项 / 新增 $NEWF 项——新改动引入语法风险或新文件未入基线）"
    fi
  fi
  rm -f "$CUR"
  echo "  js 语法巡检: $JSCOUNT 个文件（基线快照对比）"
fi

# 3) 手册渲染（Wave 基线出现）
W=$(grep -o '文档基线：Wave[0-9]*' $ROOT/dbdatasync-web/src/main/resources/public/manual/index.html | head -1)
curl -s -b "$CK" $BASE_URL/manual | grep -q "$W" && ok || bad "手册渲染未含基线 $W"
echo "  手册基线: $W"

rm -f "$CK"
echo "== 结果: PASS=$PASS FAIL=$FAIL =="
[ $FAIL -eq 0 ] && echo "SITE_INSPECT_ALL_PASS" || echo "SITE_INSPECT_HAS_FAILURE"
exit $FAIL
