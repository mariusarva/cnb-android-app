#!/usr/bin/env sh

#
# Gradle wrapper script.
# 在本地打开项目后，Android Studio 会自动补全 gradle-wrapper.jar；
# 也可使用系统已安装的 gradle 直接执行：gradle assembleDebug
#

##############################################################################
# 标准 Gradle Wrapper 入口（POSIX sh）
##############################################################################

APP_NAME="Gradle"
APP_BASE_NAME=`basename "$0"`

# 定位 JVM
if [ -n "$JAVA_HOME" ] ; then
    JAVACMD="$JAVA_HOME/bin/java"
else
    JAVACMD=`command -v java 2>/dev/null || true`
fi

if [ -z "$JAVACMD" ] || [ ! -x "$JAVACMD" ] ; then
    echo "ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH." >&2
    exit 1
fi

# 定位 wrapper jar
APP_HOME=$(cd `dirname $0` && pwd)
CLASSPATH=$APP_HOME/gradle/wrapper/gradle-wrapper.jar

if [ ! -f "$CLASSPATH" ] ; then
    echo "ERROR: gradle-wrapper.jar 不存在。请使用 Android Studio 打开项目自动生成，或使用本机 gradle 命令。" >&2
    exit 1
fi

exec "$JAVACMD" -Dorg.gradle.appname="$APP_BASE_NAME" -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
