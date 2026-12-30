external_url 'https://thomasmichels.nl/gitlab'
registry_external_url 'https://registry.thomasmichels.nl'

letsencrypt['enable'] = false
gitlab_rails['nginx']['listen_port'] = 80
gitlab_rails['nginx']['listen_https'] = false
gitlab_rails['gitlab_shell_ssh_port'] = 2222
registry_nginx['listen_port'] = 5050
registry_nginx['listen_https'] = false

puma['worker_processes'] = 0
sidekiq['concurrency'] = 10
prometheus_monitoring['enable'] = false

gitlab_rails['omniauth_enabled'] = true
gitlab_rails['omniauth_allow_single_sign_on'] = ['openid_connect']
gitlab_rails['omniauth_block_auto_created_users'] = false
gitlab_rails['omniauth_auto_sign_in_with_provider'] = 'openid_connect'
oidc_client_secret = File.read('/opt/pi-gitlab/oidc-client-secret').strip
raise 'The Keycloak client secret is empty' if oidc_client_secret.empty?

gitlab_rails['omniauth_providers'] = [
  {
    name: 'openid_connect',
    label: 'Keycloak',
    args: {
      name: 'openid_connect',
      scope: ['openid', 'profile', 'email'],
      response_type: 'code',
      issuer: 'https://login.thomasmichels.nl/realms/donna',
      discovery: true,
      client_auth_method: 'basic',
      pkce: true,
      client_options: {
        identifier: 'gitlab',
        secret: oidc_client_secret,
        redirect_uri: 'https://thomasmichels.nl/gitlab/users/auth/openid_connect/callback'
      }
    }
  }
]
