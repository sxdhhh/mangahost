package com.sevtinge.hyperceiler.provision.state;

import android.content.Intent;

public class PermissionState extends State {
    /**
     * [MangaHost] 跳过原 HyperCeiler 的权限页（Root / LSPosed / 作用域 都是
     * HyperCeiler 模块专属权限，MangaHost 不需要）。状态机会自动跳到下一页。
     */
    @Override
    public boolean isAvailable(boolean available) {
        return false;
    }

    @Override
    protected Intent createEnterIntent(boolean canBack, boolean toNext) {
        Intent intent = super.createEnterIntent(canBack, toNext);
        intent.putExtra("isShowDelayAnim", true);
        return intent;
    }
}
