package com.mqttsnet.thinglinks.job.dto;

import java.io.Serializable;

/**
 * XXL-JOB 3.x OpenAPI 响应模型，对应 {@code code/msg/data}。
 */
public class JobApiResponse<T> implements Serializable {
    private static final long serialVersionUID = 1L;

    private int code;
    private String msg;
    private T data;

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public boolean isSuccess() {
        return this.code == JobReturnT.SUCCESS_CODE;
    }
}
