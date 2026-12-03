// Job DSL for flexprice's Azure deployment pipeline, installed via:
//   sudo register-project.sh --name flexprice-azure \
//     --jobs-file jobs/flexprice-azure.groovy ...
//
// Modeled on /opt/jenkins-scripts/jobs/kcg.groovy (the house pattern for
// every project on this controller), with one deliberate difference: this
// is a plain pipelineJob, not a multibranchPipelineJob. flexprice's build/
// test/publish already run as GitHub Actions on every branch/tag upstream;
// this job only deploys an already-published version to Azure AKS on
// demand, so it does not need per-branch indexing — it is parameterized
// (APP_VERSION / CHART_VERSION) and triggered manually or by a promotion
// step, not by every push to main.

folder('Flexprice') {
    description('''
        flexprice — https://github.com/Kendralabs/flexprice
        Deploys to: Azure AKS kendra-kendralabs-aks (namespace customer-flexprice)
        Build/test/publish happen in GitHub Actions upstream; this job only
        rolls an already-published image+chart version onto AKS.
    ''')
}

pipelineJob('Flexprice/flexprice-azure') {
    definition {
        cpsScm {
            scm {
                git {
                    remote {
                        url('git@github.com:Kendralabs/flexprice.git')
                        credentials('flexprice-github-deploy-key')
                    }
                    branch('main')
                }
            }
            scriptPath('Jenkinsfile')
        }
    }
    orphanedItemStrategy {
        discardOldItems {
            numToKeep(20)
            daysToKeep(60)
        }
    }
    // No periodicFolderTrigger — this job is parameter-driven (a specific
    // APP_VERSION/CHART_VERSION to roll out), not triggered by every push.
}
