# R8 rules for the release build. The libraries ship their own.

# Keep line numbers in crash traces, under a neutral file name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
