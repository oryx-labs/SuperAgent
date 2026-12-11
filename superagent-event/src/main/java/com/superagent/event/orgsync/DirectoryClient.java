package com.superagent.event.orgsync;

import com.superagent.platform.integration.IntegrationService;

/** Reads one office suite's address book with the credentials the current company gave the integration. */
interface DirectoryClient {

    /** The integration key: feishu, dingtalk or wecom. */
    String provider();

    DirectorySnapshot fetch(IntegrationService integrations) throws Exception;
}
