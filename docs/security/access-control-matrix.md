# Access Control Matrix

| Capability | Passenger | Driver | Support | Admin |
|---|---:|---:|---:|---:|
| Own profile/ride | RW | RW | read case-scoped | read/support |
| Driver documents | no | own RW | review read | approve/reject |
| Ride commands | own | assigned | case-scoped | override audited |
| Payments/refunds | own/read | own earnings | approved refund | approve/refund |
| Pricing/configuration | no | no | no | RW audited |
