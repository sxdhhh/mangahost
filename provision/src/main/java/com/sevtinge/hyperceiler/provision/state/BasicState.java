package com.sevtinge.hyperceiler.provision.state;

public class BasicState extends State {
    /** [MangaHost] 跳过原 HyperCeiler 的基础设置页（隐藏图标 / 作用域 / 语言等）。 */
    @Override
    public boolean isAvailable(boolean available) {
        return false;
    }
}
