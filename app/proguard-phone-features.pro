# Phone-only reflective entry points. The car edition gates these features out and
# omits this file so R8 can strip the unused code.
-keep class btm.m.auraplayer.rear.RearScreenShellService { *; }

# SystemLyricPublisher reaches Media3's platform session through private fields
# ("impl", "sessionLegacyStub"); without these keeps R8 renames them and the
# reflection silently degrades to no system lyric publishing.
-keep class androidx.media3.session.MediaSession { *; }
-keep class androidx.media3.session.MediaSessionImpl { *; }
-keep class androidx.media3.session.MediaSessionLegacyStub { *; }
# getSessionCompat() returns a MediaSessionCompat; its getMediaSession() is also
# reached by name, so keep the whole legacy compat package.
-keep class androidx.media3.session.legacy.** { *; }
