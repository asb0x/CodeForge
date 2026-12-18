-keep class io.github.rosemoe.sora.** { *; }
-dontwarn org.eclipse.jgit.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn kotlin.Cloneable$DefaultImpls

# Keep kotlinx.serialization models & generated serializers for AI providers/tools/context
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep,includedescriptorclasses class io.codeforge.android.core.ai.**$$serializer { *; }
-keep,includedescriptorclasses class io.codeforge.android.core.context.**$$serializer { *; }
-keep,includedescriptorclasses class io.codeforge.android.core.aiactions.**$$serializer { *; }
-keepclassmembers class io.codeforge.android.core.ai.** { *** Companion; }
-keepclassmembers class io.codeforge.android.core.context.** { *** Companion; }
-keepclassmembers class io.codeforge.android.core.aiactions.** { *** Companion; }
