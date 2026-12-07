pipeline {
    agent any

    options {
        skipDefaultCheckout(true)
    }

    parameters {
        choice(
            name: 'ENVIRONMENT',
            choices: ['dev', 'test'],
            description: 'Выберите окружение для запуска'
        )
    }

    environment {
        PATH = "/opt/homebrew/bin:/opt/homebrew/opt/openjdk@21/bin:${env.PATH}"
        LANG = "en_US.UTF-8"
        DEPLOY_DIR = "${env.HOME}/JenkinsDeploy/AutoService"
        SOURCE_JAR = 'target/auto-service-1.0-SNAPSHOT.jar'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Build') {
            steps {
                sh 'mvn -B clean compile'
            }
        }

        stage('Static Analysis') {
            steps {
                sh 'mvn -B checkstyle:check'
            }
        }

        stage('Test') {
            steps {
                sh 'mvn -B test'
            }
            post {
                always {
                    junit 'target/surefire-reports/TEST-*.xml'
                }
            }
        }

        stage('Package') {
            steps {
                sh 'mvn -B package -DskipTests'
                archiveArtifacts artifacts: 'target/auto-service-1.0-SNAPSHOT.jar', fingerprint: true
            }
        }

        stage('Deploy') {
            steps {
                script {
                    if (!(params.ENVIRONMENT in ['dev', 'test'])) {
                        error("Допустимые окружения: dev и test (получено: ${params.ENVIRONMENT})")
                    }
                }
                sh '''
                    set -eu
                    echo "=== Проверка артефакта и конфигураций перед развертыванием ==="
                    if [ ! -f "$SOURCE_JAR" ]; then
                        echo "ОШИБКА: отсутствует собранный артефакт $SOURCE_JAR" >&2
                        exit 1
                    fi
                    for cfg in config/dev.properties config/test.properties; do
                        if [ ! -f "$cfg" ]; then
                            echo "ОШИБКА: отсутствует файл конфигурации $cfg" >&2
                            exit 1
                        fi
                    done

                    echo "=== Подготовка каталога развертывания: $DEPLOY_DIR ==="
                    mkdir -p "$DEPLOY_DIR/config" "$DEPLOY_DIR/backup"

                    if [ -f "$DEPLOY_DIR/application.jar" ]; then
                        if [ ! -r "$DEPLOY_DIR/application.jar" ]; then
                            echo "ОШИБКА: не удаётся прочитать текущий JAR для резервного копирования" >&2
                            exit 1
                        fi
                        echo "Сохранение предыдущей версии в $DEPLOY_DIR/backup/previous-application.jar"
                        cp -f "$DEPLOY_DIR/application.jar" "$DEPLOY_DIR/backup/previous-application.jar"
                        shasum -a 256 "$DEPLOY_DIR/backup/previous-application.jar"
                    else
                        echo "Предыдущая версия отсутствует (первое развертывание)."
                    fi

                    echo "=== Копирование JAR и конфигураций ==="
                    cp -f "$SOURCE_JAR" "$DEPLOY_DIR/application.jar"
                    cp -f config/dev.properties "$DEPLOY_DIR/config/dev.properties"
                    cp -f config/test.properties "$DEPLOY_DIR/config/test.properties"

                    for required in "$DEPLOY_DIR/application.jar" \
                                    "$DEPLOY_DIR/config/dev.properties" \
                                    "$DEPLOY_DIR/config/test.properties"; do
                        if [ ! -s "$required" ]; then
                            echo "ОШИБКА: после копирования отсутствует или пуст файл $required" >&2
                            exit 1
                        fi
                    done

                    echo "=== Содержимое каталога развертывания ==="
                    ls -la "$DEPLOY_DIR" "$DEPLOY_DIR/config" "$DEPLOY_DIR/backup"
                    shasum -a 256 "$DEPLOY_DIR/application.jar"
                '''
            }
        }

        stage('Run and Verify') {
            steps {
                sh '''
                    set -u
                    JAR_PATH="$DEPLOY_DIR/application.jar"
                    CONFIG_PATH="$DEPLOY_DIR/config/${ENVIRONMENT}.properties"
                    BACKUP_PATH="$DEPLOY_DIR/backup/previous-application.jar"
                    RUN_LOG="$(mktemp)"

                    rollback_and_fail() {
                        reason="$1"
                        echo "ОШИБКА Run and Verify: $reason" >&2
                        if [ -f "$BACKUP_PATH" ]; then
                            echo "Выполняется откат к предыдущей версии из $BACKUP_PATH"
                            cp -f "$BACKUP_PATH" "$JAR_PATH"
                            echo "Предыдущая версия восстановлена:"
                            shasum -a 256 "$JAR_PATH" "$BACKUP_PATH"
                        else
                            echo "Откат невозможен: предыдущая версия в $BACKUP_PATH отсутствует." >&2
                        fi
                        rm -f "$RUN_LOG"
                        exit 1
                    }

                    if [ ! -f "$JAR_PATH" ]; then
                        rollback_and_fail "не найден развёрнутый JAR $JAR_PATH"
                    fi
                    if [ ! -f "$CONFIG_PATH" ]; then
                        rollback_and_fail "не найден файл конфигурации $CONFIG_PATH"
                    fi

                    echo "=== Проверка конфигурации ($ENVIRONMENT): $CONFIG_PATH ==="
                    if ! java -Dapp.config="$CONFIG_PATH" -jar "$JAR_PATH" --check-config; then
                        rollback_and_fail "ошибка валидации конфигурации $CONFIG_PATH"
                    fi

                    echo "=== Запуск развёрнутого приложения ($ENVIRONMENT) ==="
                    if ! java -Dapp.config="$CONFIG_PATH" -jar "$JAR_PATH" > "$RUN_LOG" 2>&1; then
                        cat "$RUN_LOG"
                        rollback_and_fail "приложение завершилось с ненулевым кодом"
                    fi
                    cat "$RUN_LOG"

                    EXPECTED_POSTS=$(awk -F= '/^service\\.work-posts=/{gsub(/\\r/,"",$2); print $2}' "$CONFIG_PATH")
                    EXPECTED_MINUTES=$(awk -F= '/^service\\.slot-minutes=/{gsub(/\\r/,"",$2); print $2}' "$CONFIG_PATH")

                    if ! grep -q "Окружение: ${ENVIRONMENT}" "$RUN_LOG"; then
                        rollback_and_fail "в логе не подтверждено окружение ${ENVIRONMENT}"
                    fi
                    if ! grep -q "рабочих постов: ${EXPECTED_POSTS}" "$RUN_LOG"; then
                        rollback_and_fail "в логе не подтверждено количество постов ${EXPECTED_POSTS}"
                    fi
                    if ! grep -q "длительность слота: ${EXPECTED_MINUTES} мин." "$RUN_LOG"; then
                        rollback_and_fail "в логе не подтверждена длительность слота ${EXPECTED_MINUTES}"
                    fi
                    if ! grep -q "отклонена" "$RUN_LOG"; then
                        rollback_and_fail "в логе не зафиксирован отказ при занятости всех постов"
                    fi
                    if ! grep -q "Smoke-проверка пройдена" "$RUN_LOG"; then
                        rollback_and_fail "не найдено подтверждение завершения smoke-проверки"
                    fi

                    rm -f "$RUN_LOG"
                    echo "=== Run and Verify успешно завершён для окружения $ENVIRONMENT ==="
                '''
            }
        }
    }
}
