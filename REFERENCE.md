# EasyServers command, permission and API reference

Velocity · v1.1.0 · [nob_boy](https://github.com/nobboym) · [Setup](README.md) · [Latest release](https://github.com/nobboym/EasyServers/releases/latest)

[Commands](#commands) · [Permissions](#permissions) · [Integrations and API](#integrations-and-api) · [Placeholders](#placeholders)

## Commands

Each route ID and its aliases share one queue. Set the value of `server.<id>.permission` to your chosen permission, or leave it blank for public access. Priority permissions only affect routes using priority ordering.

### Registered commands

| Command | Aliases | Base access |
| --- | --- | --- |
| `/<server>` | `server.<id>.aliases` | Route |
| `/queue` | — | See actions |
| `/leavequeue` | — | Public |
| `/easyservers` | — | `easyservers.admin` |

### Actions

Use the base permission above together with the action permission where both apply.

| Usage | Action permission | Purpose |
| --- | --- | --- |
| `/<server>` | Route | Connect to a configured server ID or alias. The sample routes are /smp and /lobby. |
| `/queue <server>` | Route | Join the same queue as the direct command. |
| `/queue [status]` | Public | Check your position. |
| `/queue leave` | Public | Leave your current queue. |
| `/leavequeue` | Public | Leave your current queue. |
| `/easyservers status [server]` | `easyservers.admin` | Inspect or change queue operation. Also available from the proxy console. |
| `/easyservers pause <server>` | `easyservers.admin` | Inspect or change queue operation. Also available from the proxy console. |
| `/easyservers resume <server>` | `easyservers.admin` | Inspect or change queue operation. Also available from the proxy console. |
| `/easyservers reload` | `easyservers.admin` | Inspect or change queue operation. Also available from the proxy console. |

## Permissions

Proxy permissions are checked through Velocity. Configure them on the proxy. The plugin supplies no Bukkit-style defaults. Config means a permission chosen in the route settings.

Replace angle-bracketed fields with the actual name or value. A literal asterisk indicates a wildcard node.

| Node or pattern | Default or source | Purpose |
| --- | --- | --- |
| `easyservers.admin` | Proxy | Reload routes, inspect queues or pause and resume transfers. |
| `easyservers.bypass.<server>` | Proxy | Skip the queue for one route. Route access rules still apply. |
| `easyservers.priority.<number>` | Proxy | Set the global priority level. Default levels are 100, 50, 10 and 1. |
| `easyservers.priority.<server>.<number>` | Proxy | Set a priority level for a specific server. |
| `<server.<id>.permission>` | Config | Use the configured route permission. Blank allows everyone. |

## Integrations and API

| Service | Role | Details |
| --- | --- | --- |
| `Velocity server registry` | Required | Backend IDs must match the proxy configuration. |

This plugin publishes no dedicated Java API or custom events.

## Placeholders

Local tokens only work in the corresponding plugin templates. Their available values depend on the event or menu.

### Local template tokens

`{command}`, `{position}`, `{server}`, `{size}`, `{state}`, `{wait}`

[Back to setup](README.md) · [All plugins by nob_boy](https://github.com/nobboym)
