import { getDicts } from '/src/api/system/dict/data.js'
import { dictionaryOptions } from '/src/utils/dictionaryOptions.js'

export const customerDictionaryTypes = {
  industries: 'crm_customer_industry',
  scales: 'crm_customer_company_scale',
  natures: 'crm_customer_enterprise_nature',
  sources: 'crm_customer_source',
  types: 'OpportunityTypes',
  frequencies: 'OpportunityFollowupFrequency',
  invoices: 'OpportunityInvoiceTypes',
  details: 'OpportunitySourceDetails',
  taxpayers: 'crm_customer_taxpayer_type'
}

export async function loadCustomerDictionaries(includeLegacy = false) {
  const entries = await Promise.all(Object.entries(customerDictionaryTypes).map(async ([key, type]) => {
    const response = await getDicts(type)
    return [key, dictionaryOptions(response.data).filter(item => includeLegacy || item.cssClass !== 'crm-legacy')]
  }))
  return Object.fromEntries(entries)
}
