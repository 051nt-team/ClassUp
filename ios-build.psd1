@{
    # Display name used by build-ios.ps1 output.
    ProjectName = 'ClassUp_iOS'

    # Workflow file under .github/workflows on the repository's default branch.
    WorkflowFile = 'build-ios-ipa.yml'

    # Project-specific Xcode settings.
    Scheme = 'App'
    DebugConfiguration = 'Debug'
    ReleaseConfiguration = 'Release'

    # GitHub Actions artifact and the IPA file produced by the workflow.
    ArtifactName = 'classup-ios-unsigned-ipa'
    IpaFileName = 'ClassUp-ios-unsigned.ipa'

    # All downloaded output is kept under this directory, relative to the project root.
    OutputDirectory = 'dist/ios'

    # Git remote used for the "branch exists / commits pushed" checks.
    Remote = 'origin'

    # Maximum time to wait for the remote macOS build.
    TimeoutMinutes = 90

    # Used for local IPA validation after download.
    AppBundleName = 'App.app'
    WidgetExtensionName = 'ClassUpWidget.appex'
}
