//! Core of the ERP Mobile app.
//!
//! The modules without I/O (metadata, expressions, formatting, filters, routes) compile to
//! WebAssembly and are shared with the UI. The `native` feature adds the API client, sign-in,
//! offline cache, sync queue, realtime and update checker.

pub mod boot;
pub mod error;
pub mod expr;
pub mod filters;
pub mod form;
pub mod format;
pub mod html;
pub mod meta;
pub mod report;
pub mod route;
pub mod tr;
pub mod update;
pub mod value;

#[cfg(feature = "native")]
pub mod auth;
#[cfg(feature = "native")]
pub mod cache;
#[cfg(feature = "native")]
pub mod client;
#[cfg(feature = "native")]
pub mod queue;
#[cfg(feature = "native")]
pub mod realtime;

pub use error::{ApiError, ErrorKind, Result};
pub use value::Doc;
