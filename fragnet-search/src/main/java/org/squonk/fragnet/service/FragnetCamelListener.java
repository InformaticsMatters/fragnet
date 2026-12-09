/*
 * Copyright (c) 2026 Informatics Matters Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.squonk.fragnet.service;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Creates and starts the CamelContext when the web application starts and stops it when the
 * web application stops. This replaces the CDI (Weld + camel-cdi) bootstrapping that was
 * used with Camel 2.
 * <p>
 * The REST endpoints are served by the CamelHttpTransportServlet defined in web.xml.
 */
public class FragnetCamelListener implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(FragnetCamelListener.class.getName());

    private CamelContext camelContext;
    private GraphDB graphDB;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        LOG.info("Starting Camel");
        try {
            graphDB = new GraphDB();
            camelContext = new DefaultCamelContext();
            camelContext.getCamelContextExtension().setName("fragnet-search");
            camelContext.addRoutes(new FragnetSearchRouteBuilderCommon(graphDB));
            camelContext.addRoutes(new org.squonk.fragnet.service.v1.FragnetSearchRouteBuilder(graphDB));
            camelContext.addRoutes(new org.squonk.fragnet.service.v2.FragnetSearchRouteBuilder(graphDB));
            camelContext.start();
            LOG.info("Camel started");
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Failed to start Camel", e);
            throw new IllegalStateException("Failed to start Camel", e);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        LOG.info("Stopping Camel");
        if (camelContext != null) {
            try {
                camelContext.stop();
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Failed to stop Camel", e);
            }
        }
        if (graphDB != null) {
            try {
                graphDB.close();
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Failed to close GraphDB", e);
            }
        }
    }
}
