// flexprice -> Azure AKS deployment pipeline — executed by the shared Jenkins
// controller at kctl.kendralabs.com (see /opt/jenkins-scripts on that host,
// and jobs/flexprice-azure.groovy for the multibranch job definition).
//
// Scope: this pipeline is DEPLOY ONLY. Image/chart build is Jenkinsfile.build (kaniko -> ACR); the lines below describe the old GitHub Actions path and are superseded. Build/test/lint and image/chart
// publishing for flexprice already happen in GitHub Actions on the upstream
// repo (github.com/Kendralabs/flexprice):
//   - .github/workflows/test.yml            -> go test + loglint, every PR/push
//   - .github/workflows/publish-app-image.yml  -> multi-arch image to
//       kendrakendralabsacr.azurecr.io/flexprice, on `v*` tags (Trivy-scanned, signed)
//   - .github/workflows/publish-helm-chart.yml -> chart from
//       internal/ee/infrastructure/helm/flexprice/ to
//       oci://kendrakendralabsacr.azurecr.io/charts/flexprice, on `chart-v*` tags
//
// GITOPS, NOT IMPERATIVE: per the kendra/infra runbooks
// (docs/runbooks/azure-platform/02-management.md — "Upgrades: ArgoCD-driven
// ... update the image tag or chart version in the relevant
// apps/services/<cloud>/*.yaml, commit, and let ArgoCD sync"), this pipeline
// does NOT run `helm upgrade` against the cluster directly. It bumps the
// published APP_VERSION/CHART_VERSION into
// apps/services/customers/flexprice/flexprice.yaml in kendra/infra and
// commits+pushes that change; ArgoCD (already watching that path per its
// Application's automated sync policy) then rolls it out and self-heals. That
// matches how every other project on this cluster is upgraded — no project
// drives Helm directly from Jenkins.
//
// NOT YET TRUE TODAY — do not run this for real until these are resolved:
//   - kendra-kendralabs-aks / kendra-kendralabs-pg are Running/Ready as of
//     2026-12-03, so that blocker has cleared — confirmed live
//     (`az postgres flexible-server show` / cluster state), not from the
//     stale docs/cloud/azure-current-state.md snapshot this comment
//     previously cited.
//   - customer-flexprice namespace onboarding (ResourceQuota/NetworkPolicy/
//     Key Vault access policy) per docs/runbooks/azure-platform/01-creation.md
//     is being done alongside this fix (see that repo's own commit/PR).
//   - Confirmed live (2026-12-03): the `customer-product` AppProject and a
//     root Application watching apps/services/customers/ do not exist in
//     the cluster at all yet (only `kendra-services-root-azure`, which
//     watches apps/services/azure/, does) — neither the apps/services/
//     customer-template/README.md pattern mentions this gap. Both are being
//     added alongside this fix.
//   - apps/services/customers/flexprice/{redis,clickhouse}.yaml deploy
//     StatefulSets, which the `customer-product` AppProject's
//     namespaceResourceWhitelist does not currently allow — that shared
//     policy needs a deliberate, reviewed change first. Not changed here.
//   - apps/services/customers/flexprice/temporal.yaml now points at a
//     dedicated charts/temporal/values-azure-flexprice.yaml (NOT the shared
//     values-azure.yaml, which is korchestrator's own live core-temporal
//     config on a different cluster/namespace/Postgres server — reusing it
//     here would have been a correctness bug, not a simplification).
//   - Kafka has no chart, Terraform module, or Event Hubs wiring anywhere in
//     Kendralabs/kendrainfra — this is the one backing service with no
//     infra to point this pipeline at yet. Not started.
//
// TODO before first real run:
//   - Register these credentials on the Jenkins controller:
//       flexprice-infra-github-deploy-key   (SSH key with write access to
//                                            kendra/infra, used only to push
//                                            the version-bump commit below)
//   - Register the job:
//       sudo register-project.sh --name flexprice-azure \
//         --repo git@github.com:Kendralabs/flexprice.git \
//         --branches "main" \
//         --jobs-file ./jobs/flexprice-azure.groovy

pipeline {
    agent any

    options {
        ansiColor('xterm')
        timeout(time: 20, unit: 'MINUTES')
        disableConcurrentBuilds()
        lock(resource: 'flexprice-azure-deploy')
        buildDiscarder(logRotator(numToKeepStr: '40', daysToKeepStr: '60'))
    }

    parameters {
        string(name: 'APP_VERSION', defaultValue: '', description: 'Image tag already published to kendrakendralabsacr.azurecr.io/flexprice (e.g. v1.4.2 or a commit sha). Required.')
        string(name: 'CHART_VERSION', defaultValue: '', description: 'Chart version already published to oci://kendrakendralabsacr.azurecr.io/charts/flexprice (e.g. chart-v0.3.0). Required.')
        booleanParam(name: 'DRY_RUN', defaultValue: true, description: 'Render the diff against kendra/infra only; do not commit or push.')
    }

    environment {
        INFRA_REPO       = 'git@github.com:Kendralabs/kendrainfra.git'
        INFRA_APP_FILE   = 'apps/services/customers/flexprice/flexprice.yaml'
        INFRA_GIT_CRED   = 'flexprice-infra-github-deploy-key'

        RELEASE_NAME = 'flexprice'
        NAMESPACE    = 'customer-flexprice'
    }

    stages {

        stage('Validate parameters') {
            steps {
                script {
                    if (!params.APP_VERSION?.trim()) {
                        error 'APP_VERSION is required (the ghcr.io image tag to deploy).'
                    }
                    if (!params.CHART_VERSION?.trim()) {
                        error 'CHART_VERSION is required (the published chart version to deploy).'
                    }
                }
            }
        }

        stage('Clone kendra/infra') {
            steps {
                withCredentials([sshUserPrivateKey(credentialsId: env.INFRA_GIT_CRED, keyFileVariable: 'DEPLOY_KEY')]) {
                    sh """
                        rm -rf infra-checkout
                        GIT_SSH_COMMAND='ssh -i "\$DEPLOY_KEY" -o StrictHostKeyChecking=yes' \
                            git clone --depth 1 "${INFRA_REPO}" infra-checkout
                    """
                }
            }
        }

        stage('Bump chart/image version') {
            steps {
                // targetRevision is the published chart version
                // (oci://kendrakendralabsacr.azurecr.io/charts/flexprice); image.tag is
                // set via an inline Helm value override on the same
                // Application, since Argo's OCI Helm source doesn't read a
                // repo-local values file for the image tag.
                sh """
                    cd infra-checkout
                    sed -i.bak \
                        -e 's#targetRevision: .*#targetRevision: "${params.CHART_VERSION}"#' \
                        "${INFRA_APP_FILE}"
                    rm -f "${INFRA_APP_FILE}.bak"
                    python3 - "${INFRA_APP_FILE}" "${params.APP_VERSION}" <<'PY'
import re, sys
path, tag = sys.argv[1], sys.argv[2]
text = open(path).read()
param = '        - name: image.tag\\n          value: "%s"\\n' % tag
if re.search(r'- name: image\\.tag\\n\\s+value: .*\\n', text):
    text = re.sub(r'(- name: image\\.tag\\n\\s+value: ).*', lambda m: m.group(1) + '"%s"' % tag, text)
else:
    text = re.sub(r'(\\n    helm:\\n)', lambda m: m.group(1) + '      parameters:\\n' + param, text, count=1)
open(path, 'w').write(text)
PY
                    git diff -- "${INFRA_APP_FILE}"
                """
            }
        }

        stage('Commit and push') {
            when { expression { !params.DRY_RUN } }
            steps {
                withCredentials([sshUserPrivateKey(credentialsId: env.INFRA_GIT_CRED, keyFileVariable: 'DEPLOY_KEY')]) {
                    sh """
                        cd infra-checkout
                        git config user.name 'flexprice-azure-deploy'
                        git config user.email 'deploy@kendralabs.com'
                        git add "${INFRA_APP_FILE}"
                        git commit -m "deploy(flexprice): roll out ${params.APP_VERSION} / ${params.CHART_VERSION}"
                        GIT_SSH_COMMAND='ssh -i "\$DEPLOY_KEY" -o StrictHostKeyChecking=yes' git push origin HEAD:main
                    """
                }
            }
        }

        stage('Wait for ArgoCD sync') {
            when { expression { !params.DRY_RUN } }
            steps {
                // ArgoCD's automated sync (prune+selfHeal) on this
                // Application picks up the pushed commit on its own poll
                // interval; this just waits for the rollout to land rather
                // than driving it.
                sh """
                    kubectl -n "${NAMESPACE}" rollout status deployment/"${RELEASE_NAME}" --timeout=10m
                """
            }
        }
    }
}
