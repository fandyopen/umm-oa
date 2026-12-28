#!/bin/bash
# macOS 本地后端与网站共用 umm_oa_dev，正常读写，不执行自动迁移。
set -euo pipefail
umask 077
cd "$(dirname "$0")"
export PATH="/usr/bin:/bin:/usr/sbin:/sbin:$PATH"
export LANG=en_US.UTF-8
runtime="$PWD/.runtime.local"
jdk="$runtime/amazon-corretto-17.jdk/Contents/Home"
if [[ -x "$jdk/bin/javac" ]]; then
    export JAVA_HOME="$jdk"
elif [[ -z "${JAVA_HOME:-}" ]]; then
    export JAVA_HOME
    JAVA_HOME=$(/usr/libexec/java_home -v '17+')
fi
export PATH="$JAVA_HOME/bin:$PATH"
export MAVEN_USER_HOME="$runtime/m2"

if [[ "${1:-}" != --check ]]; then
    for key in DB_TARGET DB_HOST DB_PORT DB_USERNAME DB_TLS_SHA256; do
        if ! grep -Eq "^${key}=.+$" .env.database.local; then
            echo "开发库配置未完成，请填写 back/.env.database.local 中的 ${key}。未连接数据库。"
            exit 1
        fi
    done
    if lsof -nP -iTCP:8080 -sTCP:LISTEN >/dev/null; then
        echo "8080 端口已被占用，请先检查正在运行的服务。"
        exit 1
    fi
fi

echo "正在构建 UMM OA 本地后端…"
sh mvnw -B -ntp -Dmaven.repo.local="$MAVEN_USER_HOME/repository" -DskipTests clean package
(cd target && jar xf umm-oa-back-0.1.0-SNAPSHOT.jar BOOT-INF/lib)
classpath="target/local-dev:target/classes:target/BOOT-INF/lib/*"
javac -parameters -encoding UTF-8 -cp "$classpath" -d target/local-dev tools/local-dev/*.java
if [[ "${1:-}" == --check ]]; then
    exec java -ea -cp "$classpath" local.LocalDevCheck
fi
exec java -Dfile.encoding=UTF-8 -cp "$classpath" local.LocalDevServer
