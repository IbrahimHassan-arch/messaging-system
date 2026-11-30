package com.example.apigateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;

/** Starts the gateway context (no backend services needed) and checks the route table. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutesTest {

    @Autowired
    RouteLocator routeLocator;

    @Test
    void allFourRoutesAreRegistered() {
        List<Route> routes = routeLocator.getRoutes().collectList().block();
        assertThat(routes).extracting(Route::getId)
                .contains("identity", "chat-core", "realtime-http", "realtime-ws");
    }

    @Test
    void webSocketRouteTargetsTheRealtimeGateway() {
        Route ws = routeLocator.getRoutes().filter(r -> "realtime-ws".equals(r.getId())).blockFirst();
        assertThat(ws).isNotNull();
        assertThat(ws.getUri().getScheme()).isEqualTo("ws");
        assertThat(ws.getUri().getPort()).isEqualTo(8083);
    }
}
