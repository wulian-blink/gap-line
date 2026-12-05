package com.gaokao.score.app

import android.app.Application

/** 应用入口。数据仓库按需初始化，避免启动时多余 IO。 */
public class GaokaoApp : Application()
