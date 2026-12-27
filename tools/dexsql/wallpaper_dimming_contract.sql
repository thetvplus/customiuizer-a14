-- WallpaperT.apk. Decode updateMiniBitmap to verify the order of the two flags.
-- The engine supplies isWallpaperNeedMask first and getIsDarkWallpaperColor second.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor IN ('Lcom/miui/miwallpaper/wallpaperservice/impl/desktop/DesktopImageEngineImpl;',
                            'Lcom/miui/miwallpaper/wallpaperservice/impl/keyguard/KeyguardImageEngineImpl;')
       AND method_name='updateMiniBitmap')
   OR (class_descriptor='Lcom/miui/miwallpaper/manager/WallpaperServiceController;'
       AND method_name IN ('isWallpaperNeedMask','getIsDarkWallpaperColor'))
   OR (class_descriptor IN ('Lcom/miui/miwallpaper/opengl/AnimImageWallpaperRenderer;',
                            'Lcom/miui/miwallpaper/container/openGL/DesktopAnimImageWallpaperRenderer;',
                            'Lcom/miui/miwallpaper/container/openGL/KeyguardAnimImageWallpaperRenderer;')
       AND method_name IN ('updateMiniBitmap','updateMaskLayerStatus','refresh','finish'))
   OR (class_descriptor='Lcom/miui/miwallpaper/opengl/AnimatorProgram;' AND method_name='updateMaskLayerStatus')
   OR (class_descriptor='Lcom/miui/miwallpaper/opengl/AnimImageGLProgram;'
       AND method_name IN ('updateMaskLayerStatus','onDrawFrame'))
ORDER BY file_id, method_descriptor;

-- Check all callers, including overrides or a preview sharing the base renderer.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_name='updateMaskLayerStatus'
   OR (callee_class='Lcom/miui/miwallpaper/opengl/AnimImageWallpaperRenderer;' AND callee_name='finish')
ORDER BY file_id, method, callee;

-- Surface creation can replace mAnimator. Check mDark and mDarken against
-- uDarkMode and uDarken in res/raw/anim_fragment_shader.glsl.
SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/miui/miwallpaper/opengl/ImageWallpaperRenderer;' AND field_name='mAnimator')
   OR (class_descriptor='Lcom/miui/miwallpaper/opengl/AnimImageGLProgram;' AND field_name IN ('mDark','mDarken'))
ORDER BY file_id, field_descriptor;

SELECT DISTINCT file_id, method, field, using_type FROM method_field_accesses
WHERE (field_class='Lcom/miui/miwallpaper/opengl/AnimImageGLProgram;' AND field_name IN ('mDark','mDarken'))
   OR (field_class='Lcom/miui/miwallpaper/opengl/ImageWallpaperRenderer;' AND field_name='mAnimator' AND using_type='put')
ORDER BY file_id, method, field, using_type;
