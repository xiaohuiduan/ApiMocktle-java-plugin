package com.itangcent.swagger;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Api(tags = {"微信支付回调V2", "支付"})
@RestController
@RequestMapping("/pay/callback")
public class PayCallbackController {
    @ApiOperation("支付回调")
    @PostMapping("/v2")
    public String callback() { return "ok"; }
}
