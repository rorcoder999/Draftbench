package com.draftbench

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class DraftbenchApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // PDFBox loads its font metrics from assets; without this every PDF write
        // fails at the first piece of text. Cheap, and only touches local assets.
        PDFBoxResourceLoader.init(applicationContext)
    }
}
