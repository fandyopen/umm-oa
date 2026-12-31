const pending = new WeakSet()

// Vue's $emit returns the component instead of the parent listener's Promise.
// Collect synchronous submit emissions from child forms while invoking the click.
let forwarded

export function runAction(input, invoke) {
  const event = input?.domEvent || input
  const target = event?.currentTarget || event?.target
  if (!target?.setAttribute) {
    const result = invoke()
    if (forwarded && result instanceof Promise) forwarded.push(result)
    return result
  }
  const control = event.submitter || (target.tagName === 'FORM' && target.querySelector('[type="submit"]')) || target
  if (pending.has(control)) {
    event.preventDefault?.()
    event.stopImmediatePropagation?.()
    return
  }
  pending.add(control)
  const originalBusy = control.getAttribute('aria-busy')
  const originalDisabled = control.getAttribute('aria-disabled')
  control.setAttribute('aria-busy', 'true')
  control.setAttribute('aria-disabled', 'true')
  control.setAttribute('data-oa-pending', '')
  const finish = () => {
    pending.delete(control)
    control.removeAttribute('data-oa-pending')
    if (originalBusy === null) control.removeAttribute('aria-busy')
    else control.setAttribute('aria-busy', originalBusy)
    if (originalDisabled === null) control.removeAttribute('aria-disabled')
    else control.setAttribute('aria-disabled', originalDisabled)
  }

  const outer = forwarded
  const children = []
  forwarded = children
  let result
  try {
    result = invoke()
  } catch (error) {
    finish()
    throw error
  } finally {
    forwarded = outer
  }
  if (children.length) return Promise.all([result, ...children]).then(([value]) => value).finally(finish)
  if (result && typeof result !== 'function' && typeof result.then === 'function') {
    return Promise.resolve(result).finally(finish)
  }
  finish()
  return result
}
