plugins { kotlin("jvm") version "2.2.21" }

kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.setSrcDirs(listOf("../../app/src/main/java/org/example/swipe", ".."))
        kotlin.include(
            "CardGesture.kt", "FixedGallerySpec.kt", "GalleryOrder.kt", "MediaLabels.kt",
            "PreviewViewport.kt", "ReviewState.kt", "SwipeLayoutMetrics.kt", "*Checks.kt"
        )
    }
}
val suites = listOf("CardGesture", "FixedGallery", "GalleryOrder", "MediaLabels", "PreviewViewport", "ReviewState", "SwipeLayout")
suites.forEach { suite ->
    val suiteTask = tasks.register<JavaExec>("check${suite}") {
        dependsOn(tasks.named("classes"))
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set("org.example.swipe.${suite}ChecksKt")
    }
    tasks.named("check") { dependsOn(suiteTask) }
}
