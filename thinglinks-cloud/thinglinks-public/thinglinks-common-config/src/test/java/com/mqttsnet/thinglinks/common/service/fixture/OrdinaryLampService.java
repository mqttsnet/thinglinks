package com.mqttsnet.thinglinks.common.service.fixture;

/** Non-sensitive fixture whose arguments/results must remain observable when Lamp logging is enabled. */
public class OrdinaryLampService {

    public String echo(String value) {
        return "echo:" + value;
    }
}
