package com.gowoobro.snippet.core.util

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 앱 FileProvider로 캐시 파일을 다른 앱(카메라·공유 대상)에 넘기는 content:// Uri를 만든다.
 *
 * authority는 AndroidManifest의 `${applicationId}.fileprovider`,
 * 폴더 이름은 res/xml/file_paths.xml에 등록된 cache-path와 맞춰야 한다.
 */
object AppFileProvider {

    /** 카메라 촬영 임시 파일 (cacheDir/ocr_images/) */
    const val OCR_IMAGES_DIR = "ocr_images"

    /** SNS 공유 이미지 (cacheDir/share_images/) */
    const val SHARE_IMAGES_DIR = "share_images"

    private const val AUTHORITY_SUFFIX = ".fileprovider"

    /** cacheDir/[name] 폴더. 없으면 만든다. */
    fun cacheDir(context: Context, name: String): File =
        File(context.cacheDir, name).also { it.mkdirs() }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}$AUTHORITY_SUFFIX", file)
}
