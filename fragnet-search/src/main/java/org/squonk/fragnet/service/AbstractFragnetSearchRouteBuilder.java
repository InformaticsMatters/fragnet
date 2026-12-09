package org.squonk.fragnet.service;

import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.http.common.HttpMessage;
import org.squonk.fragnet.Utils;
import org.squonk.fragnet.account.AccountData;
import org.squonk.fragnet.chem.Calculator;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import java.util.*;
import java.util.logging.FileHandler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

public abstract class AbstractFragnetSearchRouteBuilder extends RouteBuilder {

    private static final Logger LOG = Logger.getLogger(AbstractFragnetSearchRouteBuilder.class.getName());

    // The Q_LOG is used to log query events,
    // anonymous events that record queries that are conducted.
    // We expect this to be a size-limited set of files.
    private Logger Q_LOG;
    private static final int LOG_FILE_SIZE = 1000000;
    private static final int LOG_FILE_COUNT = 10;
    private static final boolean LOG_FILE_APPEND = true;
    protected static final AccountData accountData = new AccountData();

    public AbstractFragnetSearchRouteBuilder(String queryLogFileName) {

        Q_LOG = Logger.getLogger(queryLogFileName);
        Q_LOG.setUseParentHandlers(false);

        // TODO - read the query logs into accountData

        String utilsLogPath = Utils.getLogPath();
        if (queryLogFileName != null && utilsLogPath != null) {
            String fileAndPath = utilsLogPath + '/' + queryLogFileName;
            FileHandler fh = null;
            try {
                fh = new FileHandler(fileAndPath,
                                     LOG_FILE_SIZE,
                                     LOG_FILE_COUNT,
                                     LOG_FILE_APPEND);
            } catch (IOException e) {
                LOG.severe("Failed to create FileHandler (" + e.getMessage() + ")");
            }
            if (fh != null) {
                // By default files are XML.
                // Set to Simple (like the console) with the format
                // that contains the date/time and the logging level like...
                //
                //   [2019-09-04 15:05:27.000-0000] INFO    | OPENED
                //
                fh.setFormatter(new SimpleFormatter() {
                    private static final String format = "[%1$tF %1$tT.%1$tL%1$tz] %2$-7s | %3$s%n";
                    @Override
                    public synchronized String format(LogRecord lr) {
                        return String.format(format,
                                             new Date(lr.getMillis()),
                                             lr.getLevel().getLocalizedName(),
                                             lr.getMessage());
                    }
                });
                LOG.info("Adding file handler (fileAndPath=" + fileAndPath + ")");
                Q_LOG.addHandler(fh);
                Q_LOG.info("OPENED");
            }
        } else {
            LOG.warning("queryLogFileName=" + queryLogFileName +
                        " getLogPath=" + utilsLogPath);
        }

    }

    protected String getUsername(Exchange exch) {
        HttpServletRequest request = getHttpServletRequest(exch);
        Principal principal = request == null ? null : request.getUserPrincipal();
        if (principal != null) {
            return principal.getName();
        } else {
            return "unauthenticated";
        }
    }

    /** Get the servlet request that this exchange originated from, or null if there is none
     * (e.g. when the route is invoked directly in a test).
     */
    protected HttpServletRequest getHttpServletRequest(Exchange exch) {
        HttpMessage httpMessage = exch.getMessage(HttpMessage.class);
        if (httpMessage == null && exch.getIn() instanceof HttpMessage) {
            httpMessage = (HttpMessage) exch.getIn();
        }
        if (httpMessage != null) {
            return httpMessage.getRequest();
        }
        return exch.getIn().getHeader(Exchange.HTTP_SERVLET_REQUEST, HttpServletRequest.class);
    }

    protected List<Calculator.Calculation> parseCalculations(String calcs) {
        List<Calculator.Calculation> calculations = new ArrayList<>();
        if (calcs != null) {
            String[] names = calcs.split(",");
            for (String name : names) {
                name = name.trim();
                if (!name.isEmpty()) {
                    LOG.finer("Adding calculation " + name);
                    calculations.add(Calculator.Calculation.valueOf(name));
                }
            }
        }
        return calculations;
    }

    /** Parse the comma separated list of suppliers into a List
     *
     * @param suppliers
     * @return
     */
    protected List<String> parseSuppliers(String suppliers) {
        if (suppliers == null || suppliers.isEmpty()) {
            return Collections.emptyList();
        } else {
            String[] values = suppliers.trim().split(" *, *");
            return Arrays.asList(values);
        }
    }

    protected void writeErrorResponse(Message message, int errorCode, String content) {
        message.setBody(content);
        message.setHeader(Exchange.HTTP_RESPONSE_CODE, errorCode);
    }

    protected void writeToNeighbourhoodQueryLog(String user, String searchType, long executionTime, int nodes, int edges, int groups) {
        String txt = String.format("%s\t%s\t%s\tnodes=%s,edges=%s,groups=%s", user, searchType, executionTime, nodes, edges, groups);
        Q_LOG.info(txt);
        if (nodes > 0) {
            accountData.incrementQueryCount(user);
        }
    }

    protected void writeToExpansionQueryLog(String user, String searchType, long executionTime, int hits, int paths) {
        String txt = String.format("%s\t%s\t%s\thits=%s,paths=%s", user, searchType, executionTime, hits, paths);
        Q_LOG.info(txt);
        if (hits > 0) {
            accountData.incrementQueryCount(user);
        }
    }

    protected void writeErrorToQueryLog(String user, String searchType, long executionTime, String msg) {
        String txt = String.format("%s\t%s\t%s\t%s", user, searchType, executionTime, msg);
        Q_LOG.severe(txt);
    }
}
