-- Query the matching launcher, framework.jar and WallpaperT.apk independently.
-- Decode both reflective lookups and check the token/zoom argument order.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor IN ('Landroid/app/WallpaperManager;', 'Landroid/view/IWindowSession$Stub$Proxy;')
       AND method_name = 'setWallpaperZoomOut')
   OR (class_descriptor = 'Lcom/miui/home/recents/anim/WallpaperElement;' AND method_name = 'updateElementProperty')
   OR (class_descriptor IN ('Lcom/miui/home/recents/anim/WallpaperElement$Companion;',
                            'Lcom/miui/home/launcher/wallpaper/WallpaperZoomManagerKt;')
       AND method_name = 'findUpdateZoomMethod')
   OR (class_descriptor = 'Lcom/miui/home/launcher/wallpaper/WallpaperZoomManager;'
       AND method_name IN ('animateWallpaperZoom','setWallpaperZoomOut'))
   OR (class_descriptor = 'Lcom/miui/home/recents/DimLayer;' AND method_name = 'isSupportDim')
   OR (class_descriptor = 'Lcom/miui/miwallpaper/manager/WallpaperServiceController;'
       AND method_name = 'noNeedDesktopWallpaperScaleAnim')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_name IN ('noNeedDesktopWallpaperScaleAnim','animateWallpaperZoom','setWallpaperZoomOut')
ORDER BY file_id, method, callee;

-- The host initializes its static final capability before resolving the zoom method.
SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE class_descriptor IN ('Lcom/miui/home/recents/anim/WallpaperElement;',
                           'Lcom/miui/home/launcher/wallpaper/WallpaperZoomManagerKt;')
  AND field_name IN ('ZOOM_ENABLED','UPDATE_ZOOM_METHOD')
ORDER BY file_id, field_descriptor;
