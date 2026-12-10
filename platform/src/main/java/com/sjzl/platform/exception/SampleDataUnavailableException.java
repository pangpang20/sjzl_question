package com.sjzl.platform.exception;

/**
 * 当前登录主体的数据范围内没有可用的样例记录。
 *
 * <p>区别于 {@link NotFoundException}（资源本身不存在）：请求合法、样例步骤存在，
 * 只是受行级（辖区/分级/时间窗）裁剪后没有任何可见记录，需回退或明确告知调用方。</p>
 */
public class SampleDataUnavailableException extends RuntimeException {

    public SampleDataUnavailableException(String message) {
        super(message);
    }
}