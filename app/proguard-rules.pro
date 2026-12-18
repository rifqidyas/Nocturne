# NewPipeExtractor uses reflection-free code but pulls in Rhino + jsoup.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.jsoup.**
-dontwarn java.beans.**
-dontwarn javax.script.**

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class dev.spooteer.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Kuromoji loads its dictionary files as Java resources next to its classes:
# keep names so the resource paths still match.
-keep class com.atilika.kuromoji.** { *; }
-dontwarn com.atilika.kuromoji.**

# Credential Manager ("Lanjutkan dengan Google"): the Play Services provider is found by reflection.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# The log's crash reports keep line numbers (read with the release's mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
