package org.squonk.fragnet.service

import spock.lang.Specification
import spock.lang.Unroll

/**
 * Tests for the Neo4j connection URL. These tests do not need a Neo4j server.
 */
class GraphDBUrlSpec extends Specification {

    void "the default scheme is bolt"() {

        expect:
        GraphDB.DEFAULT_NEO4J_SCHEME == 'bolt'
    }

    @Unroll
    void "the URL uses the #scheme scheme"() {

        expect:
        GraphDB.buildUrl(scheme, 'graph.example.com', '7687') == "${scheme}://graph.example.com:7687"

        where:
        scheme << ['bolt', 'bolt+s', 'bolt+ssc', 'neo4j', 'neo4j+s', 'neo4j+ssc']
    }

    @Unroll
    void "an unsupported scheme (#scheme) is rejected"() {

        when:
        GraphDB.buildUrl(scheme, 'graph.example.com', '7687')

        then:
        IllegalArgumentException ex = thrown()
        ex.message.contains('NEO4J_SCHEME')

        where:
        scheme << ['https', 'bolt://', 'BOLT+S', 'bolts', '']
    }
}
