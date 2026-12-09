# Fotorámeček nepoužívá reflexi ani serializaci tříd; výchozí pravidla knihoven (AndroidX, Coil) stačí.
# Zachovat čísla řádků v logu pádů pro diagnostiku.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# HeifAdapter hledá dekodér avif-coder reflexí; ponechat jeho třídy a metody.
-keep class com.radzivon.bartoshyk.avif.** { *; }
-keep class io.github.awxkee.** { *; }
