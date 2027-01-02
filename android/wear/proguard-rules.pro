# Keep readable stack traces in release builds
-keepattributes SourceFile,LineNumberTable

# Keep Wear OS manifest-bound entry points
-keep class io.github.vlgook.kstarstatus.wear.KstarTile { *; }
-keep class io.github.vlgook.kstarstatus.wear.DataService { *; }
-keep class io.github.vlgook.kstarstatus.wear.OpenActivity { *; }
