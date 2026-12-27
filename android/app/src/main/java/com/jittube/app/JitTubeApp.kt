package com.jittube.app

import android.app.Application
import com.jittube.app.data.OkHttpDownloader
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class JitTubeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val downloader = OkHttpDownloader.getInstance()
        NewPipe.init(downloader, Localization("en", "IN"), ContentCountry("IN"))
    }
}
