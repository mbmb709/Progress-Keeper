#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/modify/LevelInfoLayer.hpp>
#include <Geode/modify/LevelBrowserLayer.hpp>
#include <Geode/modify/LevelPage.hpp>
#include <Geode/modify/OptionsLayer.hpp>
#include <chrono>
#include <ctime>
using namespace geode::prelude;

namespace {
int today() {
    using namespace std::chrono;
    auto now = std::time(nullptr);
    auto t = *std::localtime(&now);
    return int(sys_days{year{1900+t.tm_year}/unsigned(1+t.tm_mon)/unsigned(t.tm_mday)}.time_since_epoch().count());
}
int balance() {
    auto m = Mod::get();
    int day = today();
    int start = m->getSavedValue<int>("start",0);
    if (!start) {
        start = day;
        m->setSavedValue("start",day);
    }
    int last = m->getSavedValue<int>("last", start);
    if (day > last) m->setSavedValue("last",day);
    return m->getSavedValue<int>("credits",0)-1-(std::max(day,last)-start);
}
bool fresh(GJGameLevel* l) {
    if (!l || l->m_levelType != GJLevelType::Saved || !l->m_demon.value() ||
        l->m_stars.value()!=10 || l->m_normalPercent.value()>=100) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    return id>0 && !stats->hasCompletedOnlineLevel(id) && !stats->hasCompletedDemonLevel(l)
        && !Mod::get()->getSavedValue<bool>(fmt::format("beat-{}",id),false);
}
void statusPopup() {
    int b=balance();
    auto msg=fmt::format("Sold: <c{}>{}</c>\n{}\n<cy>+1</c> pentru fiecare Demon nou.\n<cr>-1</c> zilnic la 00:00.",
        b<0?"r":"g", b>0?fmt::format("+{}",b):std::to_string(b),
        b<0?"Apasa Play pentru Demoni.":b==0?"Esti la zi!":"Ai zile de rezerva!");
    auto p=FLAlertLayer::create(nullptr,"Demon Debt",msg,"OK",nullptr,320.f);
    auto size=CCDirector::sharedDirector()->getWinSize();
    auto face=GJDifficultySprite::create(6,static_cast<GJDifficultyName>(0));
    if(face) {
        face->setPosition({size.width/2-106,size.height/2+57});
        face->setScale(.8f);
        p->m_mainLayer->addChild(face,20);
    }
    p->show();
}
bool locked() {
    if(balance()>=0) return false;
    statusPopup();
    return true;
}
void browse() {
    auto q=GJSearchObject::create(static_cast<SearchType>(0),"");
    q->m_difficulty="-2";
    q->m_uncompletedFilter=true;
    q->m_starFilter=true;
    CCDirector::sharedDirector()->pushScene(CCTransitionFade::create(.3f,LevelBrowserLayer::scene(q)));
}
bool shown=false;
}

class $modify(DebtMenu,MenuLayer) {
    bool init() {
        if(!MenuLayer::init()) return false;
        balance();
        if(!shown) scheduleOnce(schedule_selector(DebtMenu::welcome),.35f);
        return true;
    }
    void welcome(float) {
        if(!shown) { shown=true; statusPopup(); }
    }
    void onPlay(CCObject* s) { if(balance()<0) browse(); else MenuLayer::onPlay(s); }
    void onCreator(CCObject* s) { if(balance()<0) browse(); else MenuLayer::onCreator(s); }
    void onGarage(CCObject* s) { if(!locked()) MenuLayer::onGarage(s); }
    void onAchievements(CCObject* s) { if(!locked()) MenuLayer::onAchievements(s); }
    void onDaily(CCObject* s) { if(!locked()) MenuLayer::onDaily(s); }
    void onMyProfile(CCObject* s) { if(!locked()) MenuLayer::onMyProfile(s); }
    void onStats(CCObject* s) { if(!locked()) MenuLayer::onStats(s); }
    void onOptions(CCObject* s) { if(!locked()) MenuLayer::onOptions(s); }
    void onMoreGames(CCObject* s) { if(!locked()) MenuLayer::onMoreGames(s); }
};
class $modify(DebtOptions,OptionsLayer) {
    void onAccount(CCObject* s) { if(!locked()) OptionsLayer::onAccount(s); }
};
class $modify(DebtPage,LevelPage) {
    void onPlay(CCObject* s) { if(!locked()) LevelPage::onPlay(s); }
};
class $modify(DebtBrowser,LevelBrowserLayer) {
    bool init(GJSearchObject* q) {
        if(q && balance()<0) {
            q->m_searchType=static_cast<SearchType>(0);
            q->m_difficulty="-2";
            q->m_uncompletedFilter=true;
            q->m_completedFilter=false;
            q->m_starFilter=true;
            q->m_noStarFilter=false;
        }
        return LevelBrowserLayer::init(q);
    }
};
class $modify(DebtInfo,LevelInfoLayer) {
    void onPlay(CCObject* s) {
        if(balance()<0 && !fresh(m_level)) { statusPopup(); return; }
        LevelInfoLayer::onPlay(s);
    }
    void onGarage(CCObject* s) { if(!locked()) LevelInfoLayer::onGarage(s); }
};
class $modify(DebtPlay,PlayLayer) {
    struct Fields { bool eligible=false; };
    bool init(GJGameLevel* l,bool replay,bool skip) {
        bool eligible=!replay && fresh(l);
        if(!PlayLayer::init(l,replay,skip)) return false;
        m_fields->eligible=eligible;
        schedule(schedule_selector(DebtPlay::checkDay),1.f);
        return true;
    }
    void checkDay(float) {
        if(balance()<0 && !m_fields->eligible && !m_hasCompletedLevel) {
            unschedule(schedule_selector(DebtPlay::checkDay));
            onQuit();
        }
    }
    void levelComplete() {
        bool award=m_fields->eligible && !m_isPracticeMode && !m_isTestMode;
        PlayLayer::levelComplete();
        if(!award || m_level->m_normalPercent.value()<100) return;
        auto m=Mod::get();
        auto key=fmt::format("beat-{}",m_level->m_levelID.value());
        if(m->getSavedValue<bool>(key,false)) return;
        m->setSavedValue(key,true);
        m->setSavedValue("credits",m->getSavedValue<int>("credits",0)+1);
        Notification::create(fmt::format("Demon +1 | Sold: {}",balance()),NotificationIcon::Success)->show();
    }
};
