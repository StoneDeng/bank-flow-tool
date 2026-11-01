package com.bankflow.model;

/**
 * 银行业金融机构账户基本信息（定向查询）
 * 从"银行业金融机构账户信息"数据源中解析出的账户元数据
 */
public class BankAccountInfo {
    private String personName;      // 客户姓名
    private String idCard;          // 证件号码
    private String bankName;        // 反馈单位（开户行）
    private String cardNo;          // 卡号/账号
    private String accountType;     // 账户类别（活期储蓄/贷记卡等）
    private String accountStatus;   // 账户状态（正常/销户）
    private String openDate;        // 开户日期
    private String balance;         // 账户余额
    private String currency;        // 币种
    private String phone;           // 联系电话
    private String address;         // 住宅地址
    private String workUnit;        // 工作单位
    private String workAddress;     // 单位地址

    public BankAccountInfo() {}

    public BankAccountInfo(String personName, String idCard) {
        this.personName = personName;
        this.idCard = idCard;
    }

    // Getters and Setters
    public String getPersonName() { return personName; }
    public void setPersonName(String personName) { this.personName = personName; }

    public String getIdCard() { return idCard; }
    public void setIdCard(String idCard) { this.idCard = idCard; }

    public String getBankName() { return bankName; }
    public void setBankName(String bankName) { this.bankName = bankName; }

    public String getCardNo() { return cardNo; }
    public void setCardNo(String cardNo) { this.cardNo = cardNo; }

    public String getAccountType() { return accountType; }
    public void setAccountType(String accountType) { this.accountType = accountType; }

    public String getAccountStatus() { return accountStatus; }
    public void setAccountStatus(String accountStatus) { this.accountStatus = accountStatus; }

    public String getOpenDate() { return openDate; }
    public void setOpenDate(String openDate) { this.openDate = openDate; }

    public String getBalance() { return balance; }
    public void setBalance(String balance) { this.balance = balance; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    public String getWorkUnit() { return workUnit; }
    public void setWorkUnit(String workUnit) { this.workUnit = workUnit; }

    public String getWorkAddress() { return workAddress; }
    public void setWorkAddress(String workAddress) { this.workAddress = workAddress; }

    @Override
    public String toString() {
        return bankName + " " + cardNo + " (" + accountType + ")";
    }
}
