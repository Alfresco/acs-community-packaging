/*
 * #%L
 * Alfresco Tas Elasticsearch
 * %%
 * Copyright (C) 2026 Alfresco Software Limited
 * %%
 * This file is part of the Alfresco software.
 * If the software was purchased under a paid Alfresco license, the terms of
 * the paid license agreement will prevail.  Otherwise, the software is
 * provided under the following open source license terms:
 *
 * Alfresco is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Alfresco is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Alfresco. If not, see <http://www.gnu.org/licenses/>.
 * #L%
 */
package org.alfresco.elasticsearch.basicAuth;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import org.alfresco.tas.AlfrescoStackInitializer;
import org.alfresco.tas.SearchEngineType;

/**
 * ACS Stack Docker Compose initializer with Basic Authentication for Search Engine service (Opensearch or Elasticsearch).
 */
public class AlfrescoStackInitializerESBasicAuth extends AlfrescoStackInitializer
{

    // Default Elasticsearch credentials
    private static final String SEARCH_ENGINE_USERNAME = "elastic";
    private static final String SEARCH_ENGINE_PASSWORD = "Alfresco-Test-1!";
    private static final String OPENSEARCH_TEST_ROLE = "test_role";
    private static final String OPENSEARCH_ADMIN_USERNAME = "admin";

    @Override
    public void configureSecuritySettings(GenericContainer searchEngineContainer)
    {
        SearchEngineType usedEngine = getImagesConfig().getSearchEngineType();

        if (SearchEngineType.OPENSEARCH_ENGINE.equals(usedEngine))
        {
            configureNewUser(searchEngineContainer);
        }
    }

    private void configureNewUser(GenericContainer opensearchContainer)
    {
        String baseUrl = "http://" + opensearchContainer.getHost() + ":" + opensearchContainer.getMappedPort(9200) + "/_plugins/_security/api";

        putSecurityResource(baseUrl + "/roles/" + OPENSEARCH_TEST_ROLE, """
                {"cluster_permissions": ["cluster_all", "cluster_composite_ops"],
                 "index_permissions": [
                   {"index_patterns": ["%s"], "allowed_actions": ["*"]},
                   {"index_patterns": ["*"], "allowed_actions": ["indices:admin/get", "indices:admin/create", "indices:data/read/get"]}]}
                """.formatted(CUSTOM_ALFRESCO_INDEX));
        putSecurityResource(baseUrl + "/internalusers/" + SEARCH_ENGINE_USERNAME, """
                {"password": "%s", "backend_roles": ["all_access"], "description": "New user for testing purposes"}
                """.formatted(SEARCH_ENGINE_PASSWORD));
        putSecurityResource(baseUrl + "/rolesmapping/" + OPENSEARCH_TEST_ROLE, """
                {"users": ["%s"]}
                """.formatted(SEARCH_ENGINE_USERNAME));
    }

    private void putSecurityResource(String url, String json)
    {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", basicAuth(OPENSEARCH_ADMIN_USERNAME, SEARCH_ENGINE_PASSWORD))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json))
                .build();
        try
        {
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2)
            {
                throw new IllegalStateException("PUT " + url + " failed with " + response.statusCode() + ": " + response.body());
            }
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String basicAuth(String username, String password)
    {
        return "Basic " + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    protected GenericContainer createBatchIndexingContainer()
    {
        GenericContainer container = super.createBatchIndexingContainer();
        container.withEnv("SPRING_ELASTICSEARCH_REST_USERNAME", SEARCH_ENGINE_USERNAME);
        container.withEnv("SPRING_ELASTICSEARCH_REST_PASSWORD", SEARCH_ENGINE_PASSWORD);
        container.withEnv("ALFRESCO_REINDEX_CONTINUOUS_ALFRESCOINDEXNAME", CUSTOM_ALFRESCO_INDEX);
        return container;
    }

    @Override
    protected GenericContainer createSearchEngineContainer()
    {
        SearchEngineType usedEngine = getImagesConfig().getSearchEngineType();

        if (SearchEngineType.OPENSEARCH_ENGINE.equals(usedEngine))
        {
            return super.createOpensearchContainer()
                    .withEnv("plugins.security.disabled", "false")
                    .withEnv("OPENSEARCH_INITIAL_ADMIN_PASSWORD", SEARCH_ENGINE_PASSWORD)
                    .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "false")
                    .withEnv("plugins.security.ssl.http.enabled", "false")
                    // Port 9200 opens before the security index is ready; admin login only succeeds once it is.
                    .waitingFor(Wait.forHttp("/")
                            .withBasicCredentials(OPENSEARCH_ADMIN_USERNAME, SEARCH_ENGINE_PASSWORD)
                            .forStatusCode(200));
        }
        else
        {
            return super.createElasticContainer()
                    .withEnv("xpack.security.enabled", "true")
                    .withEnv("ELASTIC_PASSWORD", SEARCH_ENGINE_PASSWORD);
        }
    }

    @Override
    protected GenericContainer createAlfrescoContainer()
    {
        GenericContainer container = super.createAlfrescoContainer();
        String javaOpts = (String) container.getEnvMap().get("JAVA_OPTS");
        javaOpts = javaOpts + " -Delasticsearch.user=" + SEARCH_ENGINE_USERNAME + " " +
                "-Delasticsearch.password=" + SEARCH_ENGINE_PASSWORD;
        container.getEnvMap().put("JAVA_OPTS", javaOpts);
        return container;
    }
}
