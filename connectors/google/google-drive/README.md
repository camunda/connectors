# Camunda Google Drive Connector

Find the user documentation in
our [Camunda Docs](https://docs.camunda.io/docs/components/connectors/out-of-the-box-connectors/googledrive/).

## Build

```bash
mvn clean package
```

## API

### Create folder

#### Input with bearer token

```json
  {
  "authentication": {
    "authType": "bearer",
    "bearerToken": "{{secrets.GDRIVE_BEARER}}"
  },
  "resource": {
    "type": "folder",
    "name": "MyNewFolderName",
    "parent": "{{secrets.PARENT_ID}}",
    "additionalGoogleDriveProperties": {
      "description": "description"
    }
  }
}
```

#### Input with refresh token

```json
{
  "authentication": {
    "authType": "refresh",
    "oauthClientId": "{{secrets.GDRIVE_OAUTH_CLIENT_ID}}",
    "oauthClientSecret": "{{secrets.GDRIVE_OAUTH_CLIENT_SECRET}}",
    "oauthRefreshToken": "{{secrets.GDRIVE_OAUTH_REFRESH_TOKEN}}"
  },
  "resource": {
    "type": "folder",
    "additionalGoogleDriveProperties": {
      "description": "description"
    },
    "parent": "{{secrets.PARENT_ID}}",
    "name": "MyNewFolderName"
  }
}
```

#### Input with service account key

The service account key is the JSON key of a Google service account. Share the Drive folders and files the
connector should access with the service account's email address. Domain-wide delegation is not supported.

A service account has no Drive storage of its own. It can read and download files and create folders, but
creating a file with content (upload, or create from a template) in a folder owned by a user fails with
`403 Service Accounts do not have storage quota`.

```json
{
  "authentication": {
    "authType": "service_account",
    "serviceAccountKey": "{{secrets.GDRIVE_SERVICE_ACCOUNT_KEY}}"
  },
  "resource": {
    "type": "folder",
    "name": "MyNewFolderName",
    "parent": "{{secrets.PARENT_ID}}"
  }
}
```

#### Input with application default credentials

Application default credentials use the Google identity of the environment the connector runtime runs in. No
secret is configured on the task. Where the credentials are found is up to the runtime's environment, see Google's
[How Application Default Credentials works](https://docs.cloud.google.com/docs/authentication/application-default-credentials).

They are available in Self-Managed and Hybrid only: the connector refuses them when the runtime runs in SaaS
(`CAMUNDA_CONNECTOR_RUNTIME_SAAS` is set), because the identity there is not the tenant's. The same Drive sharing
and storage quota notes as for a service account key apply when the identity is a service account.

```json
{
  "authentication": {
    "authType": "adc"
  },
  "resource": {
    "type": "folder",
    "name": "MyNewFolderName",
    "parent": "{{secrets.PARENT_ID}}"
  }
}
```

### Create file

#### Input with bearer token

```json
  {
  "authentication": {
    "authType": "bearer",
    "bearerToken": "{{secrets.GDRIVE_BEARER}}"
  },
  "resource": {
    "type": "folder",
    "name": "MyNewFolder",
    "parent": "{{secrets.PARENT_ID}}",
    "additionalGoogleDriveProperties": {
      "description": " description"
    },
    "template": {
      "id": "myTemplateId",
      "variables": {
        "requests": [
          {
            "replaceAllText": {
              "containsText": {
                "text": "replaceFrom",
                "matchCase": "true"
              },
              "replaceText": "replaceTo"
            }
          }
        ]
      }
    }
  }
}
```

#### Input with refresh token

```json
  {
  "authentication": {
    "authType": "refresh",
    "oauthClientId": "{{secrets.GDRIVE_OAUTH_CLIENT_ID}}",
    "oauthClientSecret": "{{secrets.GDRIVE_OAUTH_CLIENT_SECRET}}",
    "oauthRefreshToken": "{{secrets.GDRIVE_OAUTH_REFRESH_TOKEN}}"
  },
  "resource": {
    "type": "folder",
    "name": "MyNewFolder",
    "parent": "{{secrets.PARENT_ID}}",
    "additionalGoogleDriveProperties": {
      "description": " description"
    },
    "template": {
      "id": "myTemplateId",
      "variables": {
        "requests": [
          {
            "replaceAllText": {
              "containsText": {
                "text": "replaceFrom",
                "matchCase": "true"
              },
              "replaceText": "replaceTo"
            }
          }
        ]
      }
    }
  }
}
```

### Output

```json
{
  "result": {
    "googleDriveResourceId": ".....",
    "googleDriveResourceUrl": "....."
  }
}
```

## Element Template

The element templates can be found in
the [element-templates/google-drive-connector.json](element-templates/google-drive-connector.json) file.
