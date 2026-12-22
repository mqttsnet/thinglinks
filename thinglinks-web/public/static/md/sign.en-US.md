# Signature Algorithm

Sign a request in four steps:

1. Filter and sort

Take all request parameters except byte-type parameters such as files and byte streams. Remove the sign field and any parameter with an empty value. Sort the rest by the ASCII code of the parameter name in ascending order. If the first characters are the same, compare the second characters, and so on.

2. Join

Write each sorted parameter as "name=value" and join them with &. The result is the string to sign.


3. Call the signature function

Use the `SHA256WithRSA` signature function of your language and the application private key to sign the string, then encode the result in Base64.

4. Assign the signature to the `sign` parameter and add it to the request parameters.


- Example

Suppose there is an API that returns member information:

- API name: member.info.get
- Version: 1.0
- Request method: GET
- Request parameters: name=jim&age=22&address=xx

Its business parameters are:

```
name=jim
age=22
address=xx
```

Add the common request parameters:

```
app_id=test_2020050924567817013559296
method=member.info.get
version=1.0
charset=UTF-8
timestamp=2019-06-03 15:18:29
sign=(to be generated)
```

Put the business parameters and the common parameters together and sort them by the ASCII code of the parameter name in ascending order.

The string to sign is:

```
address=xx&age=22&app_id=test_2020050924567817013559296&charset=UTF-8&method=member.info.get&name=jim&timestamp=2019-06-03 15:18:29&version=1.0
```

Use the `SHA256WithRSA` signature function of your language and the `application private key` to sign the string, then encode the result in Base64. The result is: `adfdxadsf3asdfa`

Assign this string to the `sign` parameter and add it to the request parameters. The final request parameters are:

```
name=jim
age=22
address=xx
app_id=test_2020050924567817013559296
method=member.info.get
version=1.0
charset=UTF-8
timestamp=2019-06-03 15:18:29
sign=adfdxadsf3asdfa
```

If the open platform provides an SDK, the SDK already includes these signing steps. Call the SDK methods directly to send requests.
