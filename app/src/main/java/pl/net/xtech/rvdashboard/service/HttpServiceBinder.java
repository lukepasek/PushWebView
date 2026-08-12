package pl.net.xtech.rvdashboard.service;


import android.os.Binder;

import pl.net.xtech.rvdashboard.handler.ByteDataHandler;

public class HttpServiceBinder extends Binder {

    private final HttpServer httpServer;

    public HttpServiceBinder(HttpServer httpServer) {
        this.httpServer = httpServer;
    }


    public void addContextHandler(String path, ByteDataHandler dataHandler) {
        httpServer.addContextHandler(path, dataHandler);
    }
}