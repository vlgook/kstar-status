# Keep readable stack traces in release builds
-keepattributes SourceFile,LineNumberTable

# WorkManager instantiates workers reflectively via (Context, WorkerParameters)
-keep class io.github.vlgook.kstarstatus.UpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
