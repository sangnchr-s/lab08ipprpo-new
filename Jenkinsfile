pipeline {
    agent any

    options {
        skipDefaultCheckout(true)
    }

    parameters {
        choice(name: 'APP_ENV', choices: ['dev', 'test'], description: 'Окружение автосервиса')
    }

    environment {
        PATH = "/opt/homebrew/bin:/opt/homebrew/opt/openjdk@21/bin:${env.PATH}"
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

        stage('Configuration Check') {
            steps {
                script {
                    if (!(params.APP_ENV in ['dev', 'test'])) {
                        error('Допустимые окружения: dev и test')
                    }
                    withEnv(["APP_CONFIG=config/${params.APP_ENV}.properties"]) {
                        sh 'java -jar target/auto-service-1.0-SNAPSHOT.jar --check-config'
                    }
                }
            }
        }

        stage('Environment Demo') {
            steps {
                withEnv(["APP_CONFIG=config/${params.APP_ENV}.properties"]) {
                    withCredentials([string(credentialsId: 'lab07-autoservice-status-key',
                                            variable: 'AUTOSERVICE_STATUS_KEY')]) {
                        sh 'java -jar target/auto-service-1.0-SNAPSHOT.jar --demo'
                    }
                }
            }
        }
    }
}
