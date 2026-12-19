import { describe, expect, it } from 'vitest'
import { canAdmin, canEdit, entityMatches, formatDate, route, type Space } from './platform'

const space: Space = {
  id: 'workspace-id',
  name: 'Test workspace',
  description: '',
  ownerId: 'owner-id',
  role: 'ADMIN',
  accentColour: '#7C3AED',
  hasLogo: false,
  archivedAt: null,
  version: 0,
}

describe('workspace UI permissions', () => {
  it('restricts administrative and authoring controls by role and archive status', () => {
    expect(canAdmin(space)).toBe(true)
    expect(canAdmin({ ...space, role: 'DEVELOPER' })).toBe(false)
    expect(canEdit({ ...space, role: 'DEVELOPER' })).toBe(true)
    expect(canEdit({ ...space, role: 'VIEWER' })).toBe(false)
    expect(canEdit({ ...space, role: 'OPERATOR' })).toBe(false)
    expect(canAdmin({ ...space, archivedAt: '2026-12-19' })).toBe(false)
    expect(canEdit({ ...space, archivedAt: '2026-12-19' })).toBe(false)
  })

  it('builds scoped routes and matches SQL Server and JWT UUID casing', () => {
    expect(route(space.id, 'favourites')).toBe('/app/workspaces/workspace-id/favourites')
    expect(entityMatches('A12F', 'a12f')).toBe(true)
    expect(entityMatches('A12F', 'B12F')).toBe(false)
  })

  it('interprets SQL Server datetime2 projections as UTC before formatting', () => {
    const value = '2026-12-19T23:45:00'
    const options = { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Colombo' } as const
    expect(formatDate(value, options.timeZone)).toBe(
      new Intl.DateTimeFormat(undefined, options).format(new Date(value + 'Z')),
    )
  })
})
