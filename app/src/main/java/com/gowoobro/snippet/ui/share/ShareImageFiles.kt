package com.gowoobro.snippet.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.gowoobro.snippet.core.util.AppFileProvider
import java.io.File
import java.io.FileOutputStream

/** 공유 카드 렌더러들이 같이 쓰는 크기와 PNG 저장. */
internal object ShareImageFiles {

    /** 공유 카드 크기 — 인스타그램 피드 4:5 */
    const val CARD_WIDTH = 1080
    const val CARD_HEIGHT = 1350

    /** Bitmap을 cacheDir/share_images/[fileName]에 PNG로 저장하고 FileProvider Uri를 돌려준다. */
    fun savePng(context: Context, bitmap: Bitmap, fileName: String): Uri {
        val dir = AppFileProvider.cacheDir(context, AppFileProvider.SHARE_IMAGES_DIR)
        val file = File(dir, fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return AppFileProvider.uriFor(context, file)
    }
}
