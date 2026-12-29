import { useState, useEffect } from 'react'

/** Search only while the user edits. Clearing, closing or selecting cancels pending lookups. */
export default function AutocompleteInput({
  id = 'autocomplete-input',
  value = '',
  onChange,
  onSelect,
  fetchSuggestions,
  placeholder = 'Type to search…',
  disabled = false,
  className = '',
  style = {}
}) {
  const [isOpen, setIsOpen] = useState(false)
  const [suggestions, setSuggestions] = useState([])
  const [loading, setLoading] = useState(false)
  const [selectedIndex, setSelectedIndex] = useState(-1)
  const [error, setError] = useState('')

  const [editing, setEditing] = useState(false)

  function close() {
    setEditing(false)
    setIsOpen(false)
    setSelectedIndex(-1)
    setSuggestions([])
    setLoading(false)
    setError('')
  }

  useEffect(() => {
    const query = value.trim()
    if (!editing || disabled || !query || !fetchSuggestions) return

    const controller = new AbortController()
    const { signal } = controller
    const timer = setTimeout(async () => {
      setLoading(true)
      try {
        const items = await fetchSuggestions(query, signal)
        if (signal.aborted) return
        setSuggestions(items || [])
        setIsOpen(true)
      } catch (err) {
        if (!signal.aborted) {
          setError(err.message || 'Unable to load suggestions.')
          setIsOpen(true)
        }
      } finally {
        if (!signal.aborted) setLoading(false)
      }
    }, 250)

    return () => {
      clearTimeout(timer)
      controller.abort()
    }
  }, [value, editing, disabled, fetchSuggestions])

  function handleChange(e) {
    close()
    setEditing(true)
    onChange?.(e.target.value)
  }

  // Keyboard navigation
  function handleKeyDown(e) {
    if (e.key === 'Escape') {
      e.preventDefault()
      e.stopPropagation()
      close()
      return
    }
    if (!isOpen || suggestions.length === 0) return

    if (e.key === 'ArrowDown') {
      e.preventDefault()
      e.stopPropagation()
      setSelectedIndex(prev => (prev < suggestions.length - 1 ? prev + 1 : 0))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      e.stopPropagation()
      setSelectedIndex(prev => (prev > 0 ? prev - 1 : suggestions.length - 1))
    } else if (e.key === 'Enter') {
      e.preventDefault()
      e.stopPropagation()
      if (selectedIndex >= 0 && selectedIndex < suggestions.length) {
        handleSelectSuggestion(suggestions[selectedIndex])
      }
    }
  }

  function handleSelectSuggestion(item) {
    close()
    if (onSelect) {
      onSelect(item)
    } else if (onChange) {
      onChange(item.term || item.displayText || '')
    }
  }

  const activeOptionId = selectedIndex >= 0 ? `${id}-opt-${selectedIndex}` : undefined

  return (
    <div
      className="autocomplete-container"
      style={{ position: 'relative', width: '100%', ...style }}
    >
      <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
        <input
          id={id}
          type="text"
          className={`input ${className}`}
          value={value}
          onChange={handleChange}
          onBlur={close}
          onFocus={() => setEditing(true)}
          onKeyDown={handleKeyDown}
          placeholder={placeholder}
          disabled={disabled}
          role="combobox"
          aria-autocomplete="list"
          aria-expanded={isOpen}
          aria-controls={`${id}-popup`}
          aria-activedescendant={activeOptionId}
          autoComplete="off"
          style={{ width: '100%', paddingRight: loading ? '2.5rem' : '1rem' }}
        />

        {loading && (
          <div
            style={{
              position: 'absolute',
              right: '.75rem',
              display: 'flex',
              alignItems: 'center',
              pointerEvents: 'none'
            }}
          >
            <span className="spinner spinner-sm" style={{ width: '1rem', height: '1rem' }} />
          </div>
        )}
      </div>

      {isOpen && (
        <ul
          id={`${id}-popup`}
          role="listbox"
          className="autocomplete-dropdown card shadow-lg"
          style={{
            position: 'absolute',
            top: 'calc(100% + 4px)',
            left: 0,
            right: 0,
            zIndex: 1000,
            maxHeight: '260px',
            overflowY: 'auto',
            background: 'var(--bg-card, #FFFFFF)',
            border: '1px solid var(--border, #E8E5E0)',
            borderRadius: 'var(--radius, 12px)',
            padding: '.35rem 0',
            margin: 0,
            listStyle: 'none',
            boxShadow: 'var(--shadow-lg, 0 12px 35px rgba(0, 0, 0, 0.12))'
          }}
        >
          {suggestions.length === 0 ? (
            <li
              style={{
                padding: '.85rem 1rem',
                fontSize: '.85rem',
                color: 'var(--text-muted, #999999)',
                textAlign: 'center'
              }}
            >
              {error || 'No matching suggestions found'}
            </li>
          ) : (
            suggestions.map((item, idx) => {
              const isSelected = idx === selectedIndex
              return (
                <li
                  key={idx}
                  id={`${id}-opt-${idx}`}
                  role="option"
                  aria-selected={isSelected}
                  onMouseDown={event => event.preventDefault()}
                  onClick={() => handleSelectSuggestion(item)}
                  onMouseEnter={() => setSelectedIndex(idx)}
                  style={{
                    padding: '.65rem 1rem',
                    cursor: 'pointer',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: '.75rem',
                    background: isSelected ? 'var(--accent-light, #FDF3EA)' : 'transparent',
                    borderLeft: isSelected ? '3px solid var(--accent, #E99A65)' : '3px solid transparent',
                    transition: 'all 0.15s ease'
                  }}
                >
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '2px', overflow: 'hidden' }}>
                    <span
                      style={{
                        fontSize: '.88rem',
                        fontWeight: 600,
                        color: isSelected ? 'var(--accent-dark, #C97B44)' : 'var(--text-primary, #171717)',
                        whiteSpace: 'nowrap',
                        overflow: 'hidden',
                        textOverflow: 'ellipsis'
                      }}
                    >
                      {item.term || item.displayText}
                    </span>
                    {item.displayText && item.displayText !== item.term && (
                      <span
                        style={{
                          fontSize: '.75rem',
                          color: 'var(--text-muted, #999999)',
                          whiteSpace: 'nowrap',
                          overflow: 'hidden',
                          textOverflow: 'ellipsis'
                        }}
                      >
                        {item.displayText}
                      </span>
                    )}
                  </div>

                  <div style={{ display: 'flex', alignItems: 'center', gap: '.4rem', flexShrink: 0 }}>
                    {item.referenceId && (
                      <span
                        style={{
                          fontSize: '.72rem',
                          fontFamily: 'monospace',
                          background: 'var(--bg-warm, #FAF7F2)',
                          border: '1px solid var(--border)',
                          padding: '2px 6px',
                          borderRadius: '4px',
                          color: 'var(--text-second, #666666)'
                        }}
                      >
                        {item.referenceId}
                      </span>
                    )}
                    <span
                      className={`badge ${item.category === 'BILLER' ? 'badge-neutral' : 'badge-warn'}`}
                      style={{ fontSize: '.7rem', padding: '2px 8px' }}
                    >
                      {item.category === 'BILLER' ? 'Biller' : 'Payee'}
                    </span>
                  </div>
                </li>
              )
            })
          )}
        </ul>
      )}
    </div>
  )
}
